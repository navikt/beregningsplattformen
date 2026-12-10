package no.nav.utbetaling.beregning.beregningsmottak.intern

import java.sql.SQLException
import java.time.Instant
import java.time.LocalDateTime

import com.zaxxer.hikari.HikariDataSource
import domene.stormaskinberegning.Beregningsdata
import domene.stormaskinberegning.Detaljer
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import libs.jdbc.Jdbc
import libs.jdbc.JdbcConfig
import libs.jdbc.JdbiTransactions
import libs.jdbc.TransactionUnavailableException
import libs.jdbc.Transactions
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
        var transactions: JdbiTransactions? = null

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
            transactions = JdbiTransactions(database)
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
            transactions!!.transaction {
                val handle = Transactions.currentTransaction()
                val eksternReferanse = "testmelding"
                val bevisId = StormaskinberegningRepository.lagreBevis(payload, eksternReferanse, tidspunkt)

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

            transactions!!.transaction {
                val handle = Transactions.currentTransaction()
                val bevisId = StormaskinberegningRepository.lagreBevis(payload, null, tidspunkt)

                StormaskinberegningRepository.lagreBeregning(listOf(beregning, andreBeregning), bevisId)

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

            transactions!!.transaction {
                val handle = Transactions.currentTransaction()
                val bevisId = StormaskinberegningRepository.lagreBevis(payload, null, tidspunkt)

                StormaskinberegningRepository.lagreBeregning(listOf(beregning, andreBeregning), bevisId)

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
            transactions!!.transaction {
                val handle = Transactions.currentTransaction()
                val bevisId = StormaskinberegningRepository.lagreBevis(payload, null, tidspunkt)

                StormaskinberegningRepository.lagreBeregning(emptyList(), bevisId)

                handle
                    .createQuery("SELECT COUNT(*) FROM beregningsmottak.stormaskinberegning")
                    .mapTo(Long::class.java)
                    .one() shouldBe 0L
            }
        }

        test("lagrer avvisning knyttet til beviset") {
            transactions!!.transaction {
                val handle = Transactions.currentTransaction()
                val bevisId = StormaskinberegningRepository.lagreBevis(payload, null, tidspunkt)
                val feilmelding = "Ugyldig beregningsmelding"

                StormaskinberegningRepository.lagreFeil(feilmelding, bevisId)

                handle
                    .createQuery("SELECT feilmelding FROM beregningsmottak.avvist WHERE bevistabell_id = :id")
                    .bind("id", bevisId)
                    .mapTo(String::class.java)
                    .one() shouldBe feilmelding
            }
        }

        test("avviser duplikate eksterne beregnings-ID-er") {
            val bevisId =
                transactions!!.transaction {
                    val bevisId = StormaskinberegningRepository.lagreBevis(payload, null, tidspunkt)
                    StormaskinberegningRepository.lagreBeregning(listOf(beregning), bevisId)
                    bevisId
                }

            val feil =
                shouldThrow<UnableToExecuteStatementException> {
                    transactions.transaction {
                        StormaskinberegningRepository.lagreBeregning(
                            listOf(beregning.copy(beregningsId = 456L), beregning),
                            bevisId,
                        )
                    }
                }

            feil.cause.shouldBeInstanceOf<SQLException>().sqlState shouldBe "23505"
            jdbi.useHandle<Exception> { handle ->
                handle
                    .createQuery("SELECT id FROM beregningsmottak.stormaskinberegning")
                    .mapTo(Long::class.java)
                    .list() shouldBe listOf(beregning.beregningsId)
            }
        }

        test("krever aktiv transaksjon for alle repositoryoperasjoner") {
            shouldThrow<TransactionUnavailableException> {
                StormaskinberegningRepository.lagreBevis(payload, null, tidspunkt)
            }
            shouldThrow<TransactionUnavailableException> {
                StormaskinberegningRepository.lagreBeregning(listOf(beregning), 1L)
            }
            shouldThrow<TransactionUnavailableException> {
                StormaskinberegningRepository.lagreBeregning(emptyList(), 1L)
            }
            shouldThrow<TransactionUnavailableException> {
                StormaskinberegningRepository.lagreFeil("Ugyldig melding", 1L)
            }
        }

        test("persisteringslytter committer bevis og beregninger samlet") {
            PersisteringsLytter(transactions!!).nyStormaskinberegningsmelding(
                payload,
                listOf(beregning, beregning.copy(beregningsId = 456L)),
                "testmelding",
                tidspunkt,
            )

            jdbi.useHandle<Exception> { handle ->
                handle
                    .createQuery(
                        """SELECT b.ekstern_referanse FROM beregningsmottak.bevistabell b
                           JOIN beregningsmottak.stormaskinberegning s ON s.bevistabell_id = b.id""",
                    ).mapTo(String::class.java)
                    .list() shouldBe listOf("testmelding", "testmelding")
                handle
                    .createQuery("SELECT COUNT(*) FROM beregningsmottak.bevistabell")
                    .mapTo(Long::class.java)
                    .one() shouldBe 1L
            }
        }

        test("duplikat i persisteringslytter ruller tilbake nytt bevis og alle nye beregninger") {
            val lytter = PersisteringsLytter(transactions!!)
            lytter.nyStormaskinberegningsmelding(payload, listOf(beregning), "opprinnelig", tidspunkt)

            shouldThrow<UnableToExecuteStatementException> {
                lytter.nyStormaskinberegningsmelding(
                    payload,
                    listOf(beregning.copy(beregningsId = 456L), beregning),
                    "duplikat",
                    tidspunkt,
                )
            }

            jdbi.useHandle<Exception> { handle ->
                handle
                    .createQuery("SELECT ekstern_referanse FROM beregningsmottak.bevistabell")
                    .mapTo(String::class.java)
                    .list() shouldBe listOf("opprinnelig")
                handle
                    .createQuery("SELECT id FROM beregningsmottak.stormaskinberegning")
                    .mapTo(Long::class.java)
                    .list() shouldBe listOf(beregning.beregningsId)
            }
        }

        test("rollback-only i ytre transaksjon ruller tilbake persisteringslytterens samlede skriving") {
            transactions!!.transaction {
                PersisteringsLytter(transactions).nyStormaskinberegningsmelding(payload, listOf(beregning), null, tidspunkt)
                Transactions.setRollbackOnly()
            }

            jdbi.useHandle<Exception> { handle ->
                handle
                    .createQuery("SELECT COUNT(*) FROM beregningsmottak.bevistabell")
                    .mapTo(Long::class.java)
                    .one() shouldBe 0L
                handle
                    .createQuery("SELECT COUNT(*) FROM beregningsmottak.stormaskinberegning")
                    .mapTo(Long::class.java)
                    .one() shouldBe 0L
            }
        }

        test("persisteringslytter committer avvisning sammen med bevis") {
            PersisteringsLytter(transactions!!).nyStormaskinberegningsmeldingFeil(
                payload,
                "Ugyldig beregningsmelding",
                "testmelding",
                tidspunkt,
            )

            jdbi.useHandle<Exception> { handle ->
                handle
                    .createQuery(
                        """SELECT a.feilmelding FROM beregningsmottak.avvist a
                           JOIN beregningsmottak.bevistabell b ON a.bevistabell_id = b.id
                           WHERE b.ekstern_referanse = 'testmelding'""",
                    ).mapTo(String::class.java)
                    .one() shouldBe "Ugyldig beregningsmelding"
            }
        }
    })
