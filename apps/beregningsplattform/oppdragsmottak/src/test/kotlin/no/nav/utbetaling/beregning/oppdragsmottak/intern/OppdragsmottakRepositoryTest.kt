package no.nav.utbetaling.beregning.oppdragsmottak.intern

import java.time.Instant

import com.zaxxer.hikari.HikariDataSource
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import libs.database.Database
import libs.database.DatabaseConfig
import libs.database.TransactionProvider
import libs.database.migrate
import libs.oppdrag.Fagområde
import libs.oppdrag.FagsystemId
import libs.oppdrag.Oppdrag
import org.testcontainers.containers.PostgreSQLContainer

class OppdragsmottakRepositoryTest :
    FunSpec({
        val postgres = PostgreSQLContainer<Nothing>("postgres:17-alpine")
        var dataSource: HikariDataSource? = null
        lateinit var transactionProvider: TransactionProvider

        beforeSpec {
            postgres.start()
            val database =
                Database.initialize(
                    DatabaseConfig(postgres.jdbcUrl, postgres.username, postgres.password),
                )
            dataSource = database
            database.migrate(schema = "oppdragsmottak") {
                locations("classpath:db/migration/oppdragmottak")
            }
            transactionProvider = TransactionProvider(database)
        }

        afterSpec {
            try {
                dataSource?.close()
            } finally {
                postgres.stop()
            }
        }

        beforeEach {
            transactionProvider.transaction {
                execute(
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

            transactionProvider.transaction {
                val bevisId = OppdragsmottakRepository.lagreBevis(this, Innsending(payload, "tøysete-id", Instant.now()))
                OppdragsmottakRepository.lagreAkseptert(this, oppdragsversjon.fagområde, oppdragsversjon.fagsystemId, bevisId)
                val beregningstidspunkt = Instant.now()

                OppdragsmottakRepository.finnOppdrag(
                    this,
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

            transactionProvider.transaction {
                fun lagre(
                    payload: String,
                    eksternt: Instant = tidspunkt,
                    fag: Fagområde = fagområde,
                    id: FagsystemId = fagsystemId,
                ) {
                    val bevisId = OppdragsmottakRepository.lagreBevis(this, Innsending(payload, null, eksternt))
                    OppdragsmottakRepository.lagreAkseptert(this, fag, id, bevisId)
                }

                lagre("<oppdrag>tidligere</oppdrag>", eksternt = tidspunkt.minusSeconds(1))
                lagre("<oppdrag>samme tidspunkt</oppdrag>")
                lagre("<oppdrag>senere</oppdrag>", eksternt = tidspunkt.plusSeconds(1))
                lagre("<oppdrag>annet fagområde</oppdrag>", fag = Fagområde("PEN"))
                lagre("<oppdrag>annet fagsystem</oppdrag>", id = FagsystemId("annet-testoppdrag"))

                OppdragsmottakRepository.finnOppdrag(this, fagområde, fagsystemId, tidspunkt) shouldContainExactlyInAnyOrder
                    listOf("<oppdrag>tidligere</oppdrag>", "<oppdrag>samme tidspunkt</oppdrag>")
            }
        }

        test("lagrer avvisning knyttet til beviset") {
            transactionProvider.transaction {
                val bevisId = OppdragsmottakRepository.lagreBevis(this, Innsending("<ugyldig/>", null, Instant.now()))

                OppdragsmottakRepository.lagreFeil(this, "Ugyldig oppdrag", bevisId)

                createQuery("SELECT feilmelding FROM oppdragsmottak.avvist WHERE bevistabell_id = :id")
                    .bind("id", bevisId)
                    .mapTo(String::class.java)
                    .one() shouldBe "Ugyldig oppdrag"
            }
        }
    })
