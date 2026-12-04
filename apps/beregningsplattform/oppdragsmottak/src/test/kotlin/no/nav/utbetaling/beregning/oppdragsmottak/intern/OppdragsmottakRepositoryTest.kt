package no.nav.utbetaling.beregning.oppdragsmottak.intern

import java.time.Instant

import com.zaxxer.hikari.HikariDataSource
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import libs.jdbc.Jdbc
import libs.jdbc.JdbcConfig
import libs.jdbc.migrate
import libs.oppdrag.Fagområde
import libs.oppdrag.FagsystemId
import libs.oppdrag.Oppdrag
import org.jdbi.v3.core.Jdbi
import org.testcontainers.containers.PostgreSQLContainer

class OppdragsmottakRepositoryTest :
    FunSpec({
        val postgres = PostgreSQLContainer<Nothing>("postgres:17-alpine")
        var dataSource: HikariDataSource? = null
        lateinit var jdbi: Jdbi

        beforeSpec {
            postgres.start()
            val database =
                Jdbc.initialize(
                    JdbcConfig(postgres.jdbcUrl, postgres.username, postgres.password),
                )
            dataSource = database
            database.migrate(schema = "oppdragsmottak") {
                locations("classpath:db/migration/oppdragmottak")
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
                    "TRUNCATE TABLE oppdragsmottak.avvist, oppdragsmottak.akseptert, oppdragsmottak.bevistabell",
                )
            }
        }

        test("lagrer og henter et akseptert oppdrag fra NyttOppdragDP.xml") {
            val payload =
                checkNotNull(OppdragsmottakRepositoryTest::class.java.getResource("/NyttOppdragDP.xml"))
                    .readText()
            val oppdrag = Oppdrag.fraXml(payload).shouldBeInstanceOf<Oppdrag.Utbetaling>()
            val oppdragsversjon =
                oppdrag.oppdragstidslinje
                    .first()
                    .second.values
                    .first()

            jdbi.useHandle<Exception> { handle ->
                val bevisId = OppdragsmottakRepository.lagreBevis(handle, Innsending(payload, "tøysete-id", Instant.now()))
                OppdragsmottakRepository.lagreAkseptert(handle, oppdragsversjon.fagområde, oppdragsversjon.fagsystemId, bevisId)
                val beregningstidspunkt = Instant.now()

                OppdragsmottakRepository.finnOppdrag(
                    handle,
                    oppdragsversjon.fagområde,
                    oppdragsversjon.fagsystemId,
                    beregningstidspunkt,
                ) shouldBe listOf(payload)
            }
        }

        test("finner aksepterte oppdrag for riktig fagsystem og fagområde til og med beregningstidspunktet") {
            val tidspunkt = Instant.parse("2026-01-15T12:00:00Z")
            val fagområde = Fagområde("AAP")
            val fagsystemId = FagsystemId("testoppdrag")

            jdbi.useHandle<Exception> { handle ->
                fun lagre(
                    payload: String,
                    eksternt: Instant = tidspunkt,
                    fag: Fagområde = fagområde,
                    id: FagsystemId = fagsystemId,
                ) {
                    val bevisId = OppdragsmottakRepository.lagreBevis(handle, Innsending(payload, null, eksternt))
                    OppdragsmottakRepository.lagreAkseptert(handle, fag, id, bevisId)
                }

                lagre("<oppdrag>tidligere</oppdrag>", eksternt = tidspunkt.minusSeconds(1))
                lagre("<oppdrag>samme tidspunkt</oppdrag>")
                lagre("<oppdrag>senere</oppdrag>", eksternt = tidspunkt.plusSeconds(1))
                lagre("<oppdrag>annet fagområde</oppdrag>", fag = Fagområde("PEN"))
                lagre("<oppdrag>annet fagsystem</oppdrag>", id = FagsystemId("annet-testoppdrag"))

                OppdragsmottakRepository.finnOppdrag(handle, fagområde, fagsystemId, tidspunkt) shouldContainExactlyInAnyOrder
                    listOf("<oppdrag>tidligere</oppdrag>", "<oppdrag>samme tidspunkt</oppdrag>")
            }
        }

        test("lagrer avvisning knyttet til beviset") {
            jdbi.useHandle<Exception> { handle ->
                val bevisId = OppdragsmottakRepository.lagreBevis(handle, Innsending("<ugyldig/>", null, Instant.now()))

                OppdragsmottakRepository.lagreFeil(handle, "Ugyldig oppdrag", bevisId)

                handle
                    .createQuery("SELECT feilmelding FROM oppdragsmottak.avvist WHERE bevistabell_id = :id")
                    .bind("id", bevisId)
                    .mapTo(String::class.java)
                    .one() shouldBe "Ugyldig oppdrag"
            }
        }
    })
