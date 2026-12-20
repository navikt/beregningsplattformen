package apps.beregningsplattform.beregningsmottak.intern

import java.sql.SQLException
import java.time.Instant
import java.time.LocalDateTime

import com.zaxxer.hikari.HikariDataSource
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import libs.domene.stormaskinberegning.Beregningsdata
import libs.domene.stormaskinberegning.Detaljer
import libs.jdbc.Jdbc
import libs.jdbc.JdbcConfig
import libs.jdbc.migrate
import libs.kotlinx.KotlinxJson
import org.jdbi.v3.core.Jdbi
import org.jdbi.v3.core.statement.UnableToExecuteStatementException
import org.testcontainers.containers.PostgreSQLContainer

class StormaskinberegningRepositoryTest :
    FunSpec({
        val postgres = PostgreSQLContainer<Nothing>("postgres:18-alpine")
        var dataSource: HikariDataSource? = null
        lateinit var jdbi: Jdbi

        val tidspunkt = Instant.parse("2026-01-15T12:00:00Z")
        val payload = """{"beregningsdata":[]}"""
        val beregning =
            Beregningsdata(
                beregningsId = 123L,
                oppdragGjelder = "testperson",
                tidsPktReg = LocalDateTime.of(2026, 1, 15, 13, 0),
                beregningsdetaljer = Detaljer(emptyList()),
            )

        beforeSpec {
            postgres.start()
            val database =
                Jdbc.initialize(
                    JdbcConfig(postgres.jdbcUrl, postgres.username, postgres.password),
                )
            dataSource = database
            database.migrate(schema = "beregningsmottak") {
                locations("classpath:db/migration/beregningsmottak")
            }
            jdbi = Jdbi.create(database)
        }

        afterSpec {
            try {
                dataSource?.close()
            } finally {
                postgres.stop()
            }
        }

        beforeEach {
            jdbi.useHandle<Exception> { handle ->
                handle.execute(
                    "TRUNCATE TABLE beregningsmottak.avvist, beregningsmottak.stormaskinberegning, beregningsmottak.bevistabell",
                )
            }
        }

        test("lagrer rå JSON med ekstern referanse og tidspunkt") {
            jdbi.useHandle<Exception> { handle ->
                val eksternReferanse = "testmelding"
                val bevisId = StormaskinberegningRepository.lagreBevis(handle, payload, eksternReferanse, tidspunkt)

                handle
                    .createQuery(
                        "SELECT payload, ekstern_referanse, ekstern_tidspunkt, payload_type FROM beregningsmottak.bevistabell WHERE id = :id",
                    ).bind("id", bevisId)
                    .map { row, _ ->
                        listOf(
                            row.getString("payload"),
                            row.getString("ekstern_referanse"),
                            row.getTimestamp("ekstern_tidspunkt").toInstant(),
                            row.getString("payload_type"),
                        )
                    }.one() shouldBe listOf(payload, eksternReferanse, tidspunkt, "JSON")
            }
        }

        test("lagrer flere beregninger med ekstern ID og felles bevis-ID") {
            val andreBeregning = beregning.copy(beregningsId = 456L, oppdragGjelder = "annen-testperson")

            jdbi.useHandle<Exception> { handle ->
                val bevisId = StormaskinberegningRepository.lagreBevis(handle, payload, null, tidspunkt)

                StormaskinberegningRepository.lagreBeregning(handle, listOf(beregning, andreBeregning), bevisId)

                handle
                    .createQuery("SELECT id, oppdrag_gjelder, bevistabell_id FROM beregningsmottak.stormaskinberegning")
                    .map { row, _ ->
                        Triple(row.getLong("id"), row.getString("oppdrag_gjelder"), row.getLong("bevistabell_id"))
                    }.list() shouldContainExactlyInAnyOrder
                    listOf(
                        Triple(beregning.beregningsId, beregning.oppdragGjelder, bevisId),
                        Triple(andreBeregning.beregningsId, andreBeregning.oppdragGjelder, bevisId),
                    )
            }
        }

        test("lagrer hver beregning som JSONB med versjon 1") {
            val andreBeregning = beregning.copy(beregningsId = 456L, oppdragGjelder = "annen-testperson")

            jdbi.useHandle<Exception> { handle ->
                val bevisId = StormaskinberegningRepository.lagreBevis(handle, payload, null, tidspunkt)

                StormaskinberegningRepository.lagreBeregning(handle, listOf(beregning, andreBeregning), bevisId)

                handle
                    .createQuery(
                        "SELECT beregning, versjon, pg_typeof(beregning)::text AS beregningstype FROM beregningsmottak.stormaskinberegning",
                    ).map { row, _ ->
                        row.getString("beregningstype") shouldBe "jsonb"
                        KotlinxJson.decodeFromString<Beregningsdata>(row.getString("beregning")) to row.getInt("versjon")
                    }.list() shouldContainExactlyInAnyOrder
                    listOf(beregning to 1, andreBeregning to 1)
            }
        }

        test("lagrer ingen beregninger for en tom liste") {
            jdbi.useHandle<Exception> { handle ->
                val bevisId = StormaskinberegningRepository.lagreBevis(handle, payload, null, tidspunkt)

                StormaskinberegningRepository.lagreBeregning(handle, emptyList(), bevisId)

                handle
                    .createQuery("SELECT COUNT(*) FROM beregningsmottak.stormaskinberegning")
                    .mapTo(Long::class.java)
                    .one() shouldBe 0L
            }
        }

        test("lagrer avvisning knyttet til beviset") {
            jdbi.useHandle<Exception> { handle ->
                val bevisId = StormaskinberegningRepository.lagreBevis(handle, payload, null, tidspunkt)
                val feilmelding = "Ugyldig beregningsmelding"

                StormaskinberegningRepository.lagreFeil(handle, feilmelding, bevisId)

                handle
                    .createQuery("SELECT feilmelding FROM beregningsmottak.avvist WHERE bevistabell_id = :id")
                    .bind("id", bevisId)
                    .mapTo(String::class.java)
                    .one() shouldBe feilmelding
            }
        }

        test("avviser duplikate eksterne beregnings-ID-er") {
            jdbi.useHandle<Exception> { handle ->
                val bevisId = StormaskinberegningRepository.lagreBevis(handle, payload, null, tidspunkt)
                StormaskinberegningRepository.lagreBeregning(handle, listOf(beregning), bevisId)

                val feil =
                    shouldThrow<UnableToExecuteStatementException> {
                        StormaskinberegningRepository.lagreBeregning(handle, listOf(beregning), bevisId)
                    }

                feil.cause.shouldBeInstanceOf<SQLException>().sqlState shouldBe "23505"
                handle
                    .createQuery("SELECT COUNT(*) FROM beregningsmottak.stormaskinberegning")
                    .mapTo(Long::class.java)
                    .one() shouldBe 1L
            }
        }
    })
