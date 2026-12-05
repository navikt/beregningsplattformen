package no.nav.utbetaling.beregning.oppdragsmottak.intern

import java.time.Instant

import com.zaxxer.hikari.HikariDataSource
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import libs.oppdrag.Fagområde
import libs.oppdrag.FagsystemId
import libs.oppdrag.Oppdrag
import libs.oppdrag.OppdragId
import org.flywaydb.core.Flyway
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
                HikariDataSource().apply {
                    jdbcUrl = postgres.jdbcUrl
                    username = postgres.username
                    password = postgres.password
                }
            dataSource = database
            Flyway
                .configure()
                .dataSource(database)
                .schemas("oppdragsmottak")
                .locations("classpath:db/migration/oppdragmottak")
                .load()
                .migrate()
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
                    setOf(OppdragId(oppdragsversjon.fagområde, oppdragsversjon.fagsystemId)),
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

                OppdragsmottakRepository.finnOppdrag(handle, setOf(OppdragId(fagområde, fagsystemId)), tidspunkt) shouldContainExactlyInAnyOrder
                    listOf("<oppdrag>tidligere</oppdrag>", "<oppdrag>samme tidspunkt</oppdrag>")
            }
        }

        test("finner flere oppdrags-ID-er uten å blande fagområde og fagsystem-ID") {
            val tidspunkt = Instant.parse("2026-01-15T12:00:00Z")
            val første = OppdragId(Fagområde("AAP"), FagsystemId("første-oppdrag"))
            val andre = OppdragId(Fagområde("PEN"), FagsystemId("andre-oppdrag"))

            jdbi.useHandle<Exception> { handle ->
                fun lagre(
                    payload: String,
                    id: OppdragId,
                    eksternt: Instant = tidspunkt,
                ) {
                    val bevisId = OppdragsmottakRepository.lagreBevis(handle, Innsending(payload, null, eksternt))
                    OppdragsmottakRepository.lagreAkseptert(handle, id.fagområde, id.fagsystemId, bevisId)
                }

                lagre("<oppdrag>første</oppdrag>", første, tidspunkt.minusSeconds(1))
                lagre("<oppdrag>andre</oppdrag>", andre)
                lagre("<oppdrag>første senere</oppdrag>", første, tidspunkt.plusSeconds(1))
                lagre("<oppdrag>andre senere</oppdrag>", andre, tidspunkt.plusSeconds(1))
                lagre("<oppdrag>første krysskombinasjon</oppdrag>", OppdragId(første.fagområde, andre.fagsystemId))
                lagre("<oppdrag>andre krysskombinasjon</oppdrag>", OppdragId(andre.fagområde, første.fagsystemId))
                OppdragsmottakRepository.lagreBevis(handle, Innsending("<oppdrag>ikke akseptert</oppdrag>", null, tidspunkt))

                OppdragsmottakRepository.finnOppdrag(handle, setOf(første, andre), tidspunkt) shouldContainExactlyInAnyOrder
                    listOf("<oppdrag>første</oppdrag>", "<oppdrag>andre</oppdrag>")
            }
        }

        test("returnerer tom liste når ingen oppdrags-ID-er finnes") {
            jdbi.useHandle<Exception> { handle ->
                OppdragsmottakRepository.finnOppdrag(
                    handle,
                    setOf(OppdragId(Fagområde("AAP"), FagsystemId("ukjent"))),
                    Instant.now(),
                ) shouldBe emptyList()
            }
        }

        test("returnerer tom liste for et tomt sett med oppdrags-ID-er") {
            jdbi.useHandle<Exception> { handle ->
                val tidspunkt = Instant.parse("2026-01-15T12:00:00Z")
                val bevisId = OppdragsmottakRepository.lagreBevis(handle, Innsending("<oppdrag/>", null, tidspunkt))
                OppdragsmottakRepository.lagreAkseptert(handle, Fagområde("AAP"), FagsystemId("testoppdrag"), bevisId)

                OppdragsmottakRepository.finnOppdrag(handle, emptySet(), tidspunkt) shouldBe emptyList()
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
