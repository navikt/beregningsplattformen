package apps.trekk.mq

import java.math.BigDecimal
import java.sql.SQLException
import java.sql.SQLRecoverableException
import java.sql.SQLTimeoutException
import java.sql.SQLTransientConnectionException
import java.time.LocalDate
import java.time.LocalDateTime
import javax.sql.DataSource

import kotlinx.serialization.json.Json

import apps.trekk.Metrics
import apps.trekk.TrekkService
import apps.trekk.domain.SatsType
import apps.trekk.domain.Trekkstatus
import apps.trekk.dto.Fagomraade
import apps.trekk.dto.Fagomraader
import apps.trekk.dto.Periode
import apps.trekk.dto.Perioder
import apps.trekk.dto.Trekk
import apps.trekk.dto.TrekkDTO
import apps.trekk.listener.PostgresListener
import apps.trekk.repository.TrekkperiodeRepository
import apps.trekk.repository.TrekkvedtakRepository
import apps.trekk.utils.SqlUtils.transaction
import com.ibm.mq.jakarta.jms.MQQueue
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeSameInstanceAs
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.verify
import io.mockk.verifyOrder
import jakarta.jms.JMSException
import jakarta.jms.JMSRuntimeException
import jakarta.jms.TextMessage
import libs.mq.TransactionalTestMQ

internal class TrekkConsumerTest :
    FunSpec({
        lateinit var oppsett: ConsumerFixture

        beforeEach {
            oppsett = ConsumerFixture()
        }

        afterEach {
            oppsett.consumer.close()
        }

        test("lagrer bevis og behandler gyldig JSON før mottakstransaksjonen committes") {
            val melding = oppsett.melding(gyldigMelding)
            val forventet =
                Trekk(
                    trekkvedtakId = 42L,
                    kodeTrekktype = "TEST",
                    debitorId = "testDebitor",
                    kodeTrekkAlternativ = "LOPM",
                    brukerId = "testUser",
                    tidsPktReg = LocalDateTime.of(2026, 11, 27, 12, 0),
                    fagomraader =
                        Fagomraader(
                            listOf(
                                Fagomraade(
                                    kodeFagomraade = "AAP",
                                    feilRegFagomraade = "N",
                                    tidsPktRegFagomraade = LocalDateTime.of(2026, 11, 27, 12, 0),
                                ),
                            ),
                        ),
                    perioder =
                        Perioder(
                            listOf(
                                Periode(
                                    periodeFomDato = LocalDate.of(2026, 11, 1),
                                    sats = BigDecimal("100.00"),
                                    feilRegPeriode = "N",
                                    brukerIdPeriode = "periodebruker",
                                    tidsPktRegPeriode = LocalDateTime.of(2026, 11, 27, 12, 0),
                                ),
                            ),
                        ),
                )

            oppsett.leverMelding(melding)

            verifyOrder {
                oppsett.service.lagreTrekkvedtakBevis(gyldigMelding, "ID:incoming")
                oppsett.service.lagEllerOppdaterTrekkvedtak(forventet, 42L)
                oppsett.mqObservator.onEvent(TransactionalTestMQ.Event.CommitAttempt)
            }
            verify(exactly = 1) { oppsett.service.lagreTrekkvedtakBevis(gyldigMelding, "ID:incoming") }
            verify(exactly = 1) { oppsett.service.lagEllerOppdaterTrekkvedtak(any(), any()) }
            verify(exactly = 0) { oppsett.service.registrerFeiletLagring(any(), any()) }
            oppsett.mq.events shouldBe listOf(TransactionalTestMQ.Event.CommitAttempt)
            verify(exactly = 0) { melding.acknowledge() }
            oppsett.bekreftMetrikker(suksesser = 1, feil = 0)
        }

        listOf(
            Triple("ugyldig JSON", "ugyldig json", "Ugyldig JSON eller ugyldig meldingsformat."),
            Triple("melding uten trekkfelt", "{}", "Trekkdata mangler eller er ugyldige."),
            Triple("melding med null i trekkfeltet", """{"trekk":null}""", "Trekkdata mangler eller er ugyldige."),
            Triple("melding uten obligatoriske trekkfeltverdier", """{"trekk":{}}""", "Ugyldig JSON eller ugyldig meldingsformat."),
            Triple(
                "feil type på kjent felt",
                gyldigMelding.replace(
                    "\"trekkvedtakId\": 42,",
                    "\"trekkvedtakId\": {},",
                ),
                "Ugyldig JSON eller ugyldig meldingsformat.",
            ),
            Triple(
                "melding uten obligatorisk felt",
                gyldigMelding.replace("\"kodeTrekktype\": \"TEST\",", ""),
                "Ugyldig JSON eller ugyldig meldingsformat.",
            ),
        ).forEach { (beskrivelse, innhold, feilmelding) ->
            test("$beskrivelse sendes til BOQ i samme transaksjon som mottaket") {
                val melding = oppsett.melding(innhold)

                oppsett.leverMelding(melding)

                verifyOrder {
                    oppsett.service.lagreTrekkvedtakBevis(innhold, "ID:incoming")
                    oppsett.service.registrerFeiletLagring(42L, feilmelding)
                    oppsett.mqObservator.onEvent(TransactionalTestMQ.Event.SendAttempt("test.error", innhold))
                    oppsett.mqObservator.onEvent(TransactionalTestMQ.Event.CommitAttempt)
                }
                verify(exactly = 1) { oppsett.service.lagreTrekkvedtakBevis(innhold, "ID:incoming") }
                verify(exactly = 0) { oppsett.service.lagEllerOppdaterTrekkvedtak(any(), any()) }
                verify(exactly = 1) { oppsett.service.registrerFeiletLagring(any(), any()) }
                oppsett.ventetider shouldBe emptyList()
                oppsett.bekreftVideresending(innhold)
                verify(exactly = 0) { melding.acknowledge() }
                oppsett.bekreftMetrikker(suksesser = 0, feil = 1)
            }
        }

        listOf(
            Triple(
                "valideringsfeil",
                IllegalArgumentException("Ugyldig verdi: sensitiv verdi"),
                "Trekkdata mangler eller er ugyldige.",
            ),
            Triple(
                "SQL-datafeil med tilstand 22003",
                SQLException("Sensitive verdier i databasefeilen", "22003"),
                "Databasefeil (SQLSTATE 22003).",
            ),
            Triple(
                "SQL-datafeil med tilstand 22001",
                SQLException("Sensitive verdier i databasefeilen", "22001"),
                "Databasefeil (SQLSTATE 22001).",
            ),
        ).forEach { (beskrivelse, feil, feilmelding) ->
            test("sender $beskrivelse til BOQ med originalt meldingsinnhold og lagrer trygg feilmelding") {
                val melding = oppsett.melding(gyldigMelding)
                every { oppsett.service.lagEllerOppdaterTrekkvedtak(any(), any()) } throws feil

                oppsett.leverMelding(melding)

                verifyOrder {
                    oppsett.service.lagreTrekkvedtakBevis(gyldigMelding, "ID:incoming")
                    oppsett.service.lagEllerOppdaterTrekkvedtak(any(), 42L)
                    oppsett.service.registrerFeiletLagring(42L, feilmelding)
                    oppsett.mqObservator.onEvent(TransactionalTestMQ.Event.SendAttempt("test.error", gyldigMelding))
                    oppsett.mqObservator.onEvent(TransactionalTestMQ.Event.CommitAttempt)
                }
                verify(exactly = 1) { oppsett.service.lagreTrekkvedtakBevis(gyldigMelding, "ID:incoming") }
                verify(exactly = 1) { oppsett.service.lagEllerOppdaterTrekkvedtak(any(), 42L) }
                verify(exactly = 1) { oppsett.service.registrerFeiletLagring(any(), any()) }
                oppsett.ventetider shouldBe emptyList()
                oppsett.bekreftVideresending(gyldigMelding)
                verify(exactly = 0) { melding.acknowledge() }
                oppsett.bekreftMetrikker(suksesser = 0, feil = 1)
            }
        }

        listOf(
            Triple("tilkoblingsfeil", SQLException("Databasen er ikke tilgjengelig", "08006"), listOf(1_000L, 2_000L)),
            Triple("deadlock", SQLException("Transaksjonen må prøves på nytt", "40P01"), listOf(1_000L, 2_000L)),
            Triple("SQL-feil uten tilstandskode", SQLException("Ukjent databasefeil"), emptyList()),
            Triple("integritetsbrudd", SQLException("En unik nøkkel finnes allerede", "23505"), emptyList()),
            Triple("SQL-syntaksfeil", SQLException("Ugyldig spørring", "42601"), emptyList()),
            Triple("uventet feil i tjenesten", IllegalStateException("En forventet rad mangler"), emptyList()),
        ).forEach { (beskrivelse, feil, ventetider) ->
            test("ruller tilbake mottaket ved $beskrivelse uten å sende til BOQ") {
                val melding = oppsett.melding(gyldigMelding)
                val antallForsoek = ventetider.size + 1
                every { oppsett.service.lagEllerOppdaterTrekkvedtak(any(), any()) } throws feil

                shouldThrow<Exception> { oppsett.leverMelding(melding) } shouldBeSameInstanceAs feil

                verifyOrder {
                    oppsett.service.lagreTrekkvedtakBevis(gyldigMelding, "ID:incoming")
                    oppsett.service.lagEllerOppdaterTrekkvedtak(any(), 42L)
                    oppsett.service.registrerFeiletLagring(42L, any())
                    oppsett.mqObservator.onEvent(TransactionalTestMQ.Event.Rollback)
                }
                verify(exactly = antallForsoek) { oppsett.service.lagreTrekkvedtakBevis(gyldigMelding, "ID:incoming") }
                verify(exactly = antallForsoek) { oppsett.service.lagEllerOppdaterTrekkvedtak(any(), 42L) }
                verify(exactly = 1) { oppsett.service.registrerFeiletLagring(42L, any()) }
                oppsett.ventetider shouldBe ventetider
                oppsett.mq.events shouldBe listOf(TransactionalTestMQ.Event.Rollback)
                verify(exactly = 0) { melding.acknowledge() }
                oppsett.bekreftMetrikker(suksesser = 0, feil = 0)
            }
        }

        listOf(
            "tilkoblingsfeil" to SQLException("Mistet forbindelse", "08006"),
            "serialiseringsfeil" to SQLException("Transaksjonskonflikt", "40001"),
            "deadlock" to SQLException("Deadlock", "40P01"),
            "låsefeil" to SQLException("Kunne ikke ta låsen", "55P03"),
            "administrativ stans" to SQLException("Databasen stopper", "57P01"),
            "databasekrasj" to SQLException("Databasen startet på nytt", "57P02"),
            "database under oppstart" to SQLException("Databasen er ikke klar", "57P03"),
            "midlertidig tilkoblingsfeil uten SQLSTATE" to SQLTransientConnectionException("Ingen ledig forbindelse"),
            "tidsavbrudd uten SQLSTATE" to SQLTimeoutException("Spørringen tok for lang tid"),
            "gjenopprettbar feil uten SQLSTATE" to SQLRecoverableException("Forbindelsen må gjenopprettes"),
        ).forEach { (beskrivelse, feil) ->
            test("behandler meldingen på nytt etter $beskrivelse") {
                var antallForsoek = 0
                every { oppsett.service.lagEllerOppdaterTrekkvedtak(any(), any()) } answers {
                    if (++antallForsoek == 1) throw feil
                }

                oppsett.leverMelding(oppsett.melding(gyldigMelding))

                verify(exactly = 2) { oppsett.service.lagreTrekkvedtakBevis(gyldigMelding, "ID:incoming") }
                verify(exactly = 2) { oppsett.service.lagEllerOppdaterTrekkvedtak(any(), 42L) }
                verify(exactly = 0) { oppsett.service.registrerFeiletLagring(any(), any()) }
                oppsett.ventetider shouldBe listOf(1_000L)
                oppsett.mq.events shouldBe listOf(TransactionalTestMQ.Event.CommitAttempt)
                oppsett.bekreftMetrikker(suksesser = 1, feil = 0)
            }
        }

        listOf("bevislagring" to 1, "vedtakslagring" to 3).forEach { (operasjon, antallVedtakslagringer) ->
            test("lykkes på tredje forsøk ved midlertidig feil i $operasjon") {
                var antallForsoek = 0
                val feil = SQLException("Midlertidig databasefeil", "08006")
                if (operasjon == "bevislagring") {
                    every { oppsett.service.lagreTrekkvedtakBevis(any(), any()) } answers {
                        if (++antallForsoek < 3) throw feil
                        42L
                    }
                } else {
                    every { oppsett.service.lagEllerOppdaterTrekkvedtak(any(), any()) } answers {
                        if (++antallForsoek < 3) throw feil
                    }
                }

                oppsett.leverMelding(oppsett.melding(gyldigMelding))

                verify(exactly = 3) { oppsett.service.lagreTrekkvedtakBevis(gyldigMelding, "ID:incoming") }
                verify(exactly = antallVedtakslagringer) {
                    oppsett.service.lagEllerOppdaterTrekkvedtak(any(), 42L)
                }
                verify(exactly = 0) { oppsett.service.registrerFeiletLagring(any(), any()) }
                oppsett.ventetider shouldBe listOf(1_000L, 2_000L)
                oppsett.mq.events shouldBe listOf(TransactionalTestMQ.Event.CommitAttempt)
                oppsett.bekreftMetrikker(suksesser = 1, feil = 0)
            }
        }

        test("deler forsøksgrensen mellom bevislagring og vedtakslagring") {
            var bevisforsoek = 0
            every { oppsett.service.lagreTrekkvedtakBevis(any(), any()) } answers {
                if (++bevisforsoek == 1) throw SQLException("Bevislagring feilet", "08006")
                42L
            }
            val feil = SQLException("Vedtakslagring feilet", "40001")
            every { oppsett.service.lagEllerOppdaterTrekkvedtak(any(), any()) } throws feil

            shouldThrow<SQLException> { oppsett.leverMelding(oppsett.melding(gyldigMelding)) } shouldBe feil

            verify(exactly = 3) { oppsett.service.lagreTrekkvedtakBevis(gyldigMelding, "ID:incoming") }
            verify(exactly = 2) { oppsett.service.lagEllerOppdaterTrekkvedtak(any(), 42L) }
            verify(exactly = 1) { oppsett.service.registrerFeiletLagring(42L, "Databasefeil (SQLSTATE 40001).") }
            oppsett.ventetider shouldBe listOf(1_000L, 2_000L)
            oppsett.mq.events shouldBe listOf(TransactionalTestMQ.Event.Rollback)
            oppsett.bekreftMetrikker(suksesser = 0, feil = 0)
        }

        test("ruller tilbake etter tre mislykkede forsøk på bevislagring") {
            val feil = SQLException("Bevistabellen er utilgjengelig", "08006")
            every { oppsett.service.lagreTrekkvedtakBevis(any(), any()) } throws feil

            shouldThrow<SQLException> { oppsett.leverMelding(oppsett.melding(gyldigMelding)) } shouldBe feil

            verify(exactly = 3) { oppsett.service.lagreTrekkvedtakBevis(gyldigMelding, "ID:incoming") }
            verify(exactly = 0) { oppsett.service.lagEllerOppdaterTrekkvedtak(any(), any()) }
            verify(exactly = 0) { oppsett.service.registrerFeiletLagring(any(), any()) }
            oppsett.ventetider shouldBe listOf(1_000L, 2_000L)
            oppsett.mq.events shouldBe listOf(TransactionalTestMQ.Event.Rollback)
            oppsett.bekreftMetrikker(suksesser = 0, feil = 0)
        }

        test("registrerer bare siste databasefeil etter at alle forsøk er brukt opp") {
            val feil =
                listOf(
                    SQLException("Første forsøk feilet", "40001"),
                    SQLException("Andre forsøk feilet", "08006"),
                    SQLException("Tredje forsøk feilet", "57P03"),
                )
            var antallForsoek = 0
            every { oppsett.service.lagEllerOppdaterTrekkvedtak(any(), any()) } answers {
                throw feil[antallForsoek++]
            }
            every { oppsett.service.registrerFeiletLagring(any(), any()) } answers {
                antallForsoek shouldBe 3
                oppsett.ventetider shouldBe listOf(1_000L, 2_000L)
            }

            shouldThrow<SQLException> { oppsett.leverMelding(oppsett.melding(gyldigMelding)) } shouldBeSameInstanceAs feil.last()

            verify(exactly = 3) { oppsett.service.lagreTrekkvedtakBevis(gyldigMelding, "ID:incoming") }
            verify(exactly = 3) { oppsett.service.lagEllerOppdaterTrekkvedtak(any(), 42L) }
            verify(exactly = 1) { oppsett.service.registrerFeiletLagring(42L, "Databasefeil (SQLSTATE 57P03).") }
            verify(exactly = 1) { oppsett.service.registrerFeiletLagring(any(), any()) }
            verifyOrder {
                oppsett.service.registrerFeiletLagring(42L, "Databasefeil (SQLSTATE 57P03).")
                oppsett.mqObservator.onEvent(TransactionalTestMQ.Event.Rollback)
            }
            oppsett.mq.events shouldBe listOf(TransactionalTestMQ.Event.Rollback)
            oppsett.bekreftMetrikker(suksesser = 0, feil = 0)
        }

        test("sender datafeil etter en midlertidig feil til BOQ uten flere forsøk") {
            var antallForsoek = 0
            every { oppsett.service.lagEllerOppdaterTrekkvedtak(any(), any()) } answers {
                if (++antallForsoek == 1) throw SQLException("Midlertidig databasefeil", "08006")
                throw SQLException("Beløpet er for stort", "22003")
            }

            oppsett.leverMelding(oppsett.melding(gyldigMelding))

            verify(exactly = 2) { oppsett.service.lagEllerOppdaterTrekkvedtak(any(), 42L) }
            verify(exactly = 1) { oppsett.service.registrerFeiletLagring(42L, "Databasefeil (SQLSTATE 22003).") }
            oppsett.ventetider shouldBe listOf(1_000L)
            oppsett.bekreftVideresending(gyldigMelding)
            oppsett.bekreftMetrikker(suksesser = 0, feil = 1)
        }

        test("forsøker ikke SQL-datafeil på nytt selv om feiltypen er midlertidig") {
            every { oppsett.service.lagEllerOppdaterTrekkvedtak(any(), any()) } throws SQLTimeoutException("Ugyldige data", "22003")

            oppsett.leverMelding(oppsett.melding(gyldigMelding))

            verify(exactly = 1) { oppsett.service.lagEllerOppdaterTrekkvedtak(any(), 42L) }
            oppsett.ventetider shouldBe emptyList()
            oppsett.bekreftVideresending(gyldigMelding)
            oppsett.bekreftMetrikker(suksesser = 0, feil = 1)
        }

        listOf(
            Triple(
                "databasefeil uten SQLSTATE",
                SQLException("Sensitive verdier i databasefeilen"),
                "Databasefeil uten gyldig SQLSTATE.",
            ),
            Triple(
                "databasefeil med ugyldig SQLSTATE",
                SQLException("Sensitive verdier i databasefeilen", "sensitive verdier"),
                "Databasefeil uten gyldig SQLSTATE.",
            ),
            Triple(
                "uventet feil",
                IllegalStateException("Sensitiv verdi i feilmeldingen"),
                "Uventet feil ved behandling av trekkmeldingen.",
            ),
        ).forEach { (beskrivelse, feil, feilmelding) ->
            test("ruller tilbake ved $beskrivelse og lagrer trygg feilmelding") {
                every { oppsett.service.lagEllerOppdaterTrekkvedtak(any(), any()) } throws feil

                shouldThrow<Exception> { oppsett.leverMelding(oppsett.melding(gyldigMelding)) } shouldBeSameInstanceAs feil

                verify(exactly = 1) { oppsett.service.lagEllerOppdaterTrekkvedtak(any(), 42L) }
                verify(exactly = 1) { oppsett.service.registrerFeiletLagring(42L, feilmelding) }
                verify(exactly = 1) { oppsett.service.registrerFeiletLagring(any(), any()) }
                oppsett.ventetider shouldBe emptyList()
                oppsett.mq.events shouldBe listOf(TransactionalTestMQ.Event.Rollback)
                oppsett.bekreftMetrikker(suksesser = 0, feil = 0)
            }
        }

        listOf(
            Triple("valideringsfeil", { IllegalArgumentException("Ugyldig trekk") }, 1),
            Triple("databasefeil", { SQLException("Vedtakslagring feilet", "40001") }, 3),
        ).forEach { (beskrivelse, lagFeil, antallForsoek) ->
            test("bevarer opprinnelig $beskrivelse og undertrykte feil når feilstatus ikke kan lagres") {
                val feil = lagFeil()
                val tidligereFeil = IllegalStateException("En tidligere feil")
                feil.addSuppressed(tidligereFeil)
                val registreringsfeil = SQLException("Databasen er utilgjengelig", "08006")
                every { oppsett.service.lagEllerOppdaterTrekkvedtak(any(), any()) } throws feil
                every { oppsett.service.registrerFeiletLagring(any(), any()) } throws registreringsfeil

                shouldThrow<Exception> { oppsett.leverMelding(oppsett.melding(gyldigMelding)) } shouldBeSameInstanceAs feil

                feil.suppressed.toList() shouldBe listOf(tidligereFeil, registreringsfeil)
                verify(exactly = 1) { oppsett.service.registrerFeiletLagring(42L, any()) }
                verify(exactly = antallForsoek) { oppsett.service.lagEllerOppdaterTrekkvedtak(any(), 42L) }
                verifyOrder {
                    oppsett.service.registrerFeiletLagring(42L, any())
                    oppsett.mqObservator.onEvent(TransactionalTestMQ.Event.Rollback)
                }
                oppsett.mq.events shouldBe listOf(TransactionalTestMQ.Event.Rollback)
                oppsett.bekreftMetrikker(suksesser = 0, feil = 0)
            }
        }

        test("kaster opprinnelig feil videre når feilregistreringen kaster samme feilobjekt") {
            val feil = IllegalArgumentException("Ugyldig trekk")
            every { oppsett.service.lagEllerOppdaterTrekkvedtak(any(), any()) } throws feil
            every { oppsett.service.registrerFeiletLagring(any(), any()) } throws feil

            shouldThrow<IllegalArgumentException> { oppsett.leverMelding(oppsett.melding(gyldigMelding)) } shouldBeSameInstanceAs feil

            feil.suppressed.toList() shouldBe emptyList()
            verify(exactly = 1) { oppsett.service.lagEllerOppdaterTrekkvedtak(any(), 42L) }
            verify(exactly = 1) { oppsett.service.registrerFeiletLagring(42L, "Trekkdata mangler eller er ugyldige.") }
            oppsett.ventetider shouldBe emptyList()
            oppsett.mq.events shouldBe listOf(TransactionalTestMQ.Event.Rollback)
            oppsett.bekreftMetrikker(suksesser = 0, feil = 0)
        }

        test("sender ikke datafeil ved bevislagring til BOQ etter et tidligere vellykket bevisforsøk") {
            var antallForsoek = 0
            val feil = SQLException("Bevislagring feilet", "22001")
            every { oppsett.service.lagreTrekkvedtakBevis(any(), any()) } answers {
                if (++antallForsoek == 1) 42L else throw feil
            }
            every { oppsett.service.lagEllerOppdaterTrekkvedtak(any(), any()) } throws SQLException("Midlertidig feil", "40001")

            shouldThrow<SQLException> { oppsett.leverMelding(oppsett.melding(gyldigMelding)) } shouldBe feil

            verify(exactly = 1) { oppsett.service.registrerFeiletLagring(42L, "Databasefeil (SQLSTATE 22001).") }
            oppsett.ventetider shouldBe listOf(1_000L)
            oppsett.mq.events shouldBe listOf(TransactionalTestMQ.Event.Rollback)
        }

        test("starter med ny forsøksgrense ved ny MQ-levering") {
            val melding = oppsett.melding(gyldigMelding)
            every { oppsett.service.lagEllerOppdaterTrekkvedtak(any(), any()) } throws SQLException("Mistet forbindelse", "08006")

            shouldThrow<SQLException> { oppsett.leverMelding(melding) }
            every { oppsett.service.lagEllerOppdaterTrekkvedtak(any(), any()) } just Runs

            oppsett.leverMelding(melding)

            verify(exactly = 4) { oppsett.service.lagEllerOppdaterTrekkvedtak(any(), 42L) }
            oppsett.ventetider shouldBe listOf(1_000L, 2_000L)
            oppsett.mq.events shouldBe listOf(TransactionalTestMQ.Event.Rollback, TransactionalTestMQ.Event.CommitAttempt)
            oppsett.bekreftMetrikker(suksesser = 1, feil = 0)
        }

        test("avbryter retry og bevarer avbruddsflagget når ventingen avbrytes") {
            val avbrudd = InterruptedException("Avslutter konsumenten")
            oppsett.ventefeil = avbrudd
            every { oppsett.service.lagEllerOppdaterTrekkvedtak(any(), any()) } throws SQLException("Mistet forbindelse", "08006")

            try {
                shouldThrow<InterruptedException> { oppsett.leverMelding(oppsett.melding(gyldigMelding)) } shouldBe avbrudd

                Thread.currentThread().isInterrupted shouldBe true
                verify(exactly = 1) { oppsett.service.lagEllerOppdaterTrekkvedtak(any(), 42L) }
                verify(exactly = 1) { oppsett.service.registrerFeiletLagring(42L, "Behandlingen ble avbrutt.") }
                oppsett.ventetider shouldBe listOf(1_000L)
                oppsett.mq.events shouldBe listOf(TransactionalTestMQ.Event.Rollback)
                oppsett.bekreftMetrikker(suksesser = 0, feil = 0)
            } finally {
                Thread.interrupted()
            }
        }

        test("ruller tilbake mottaket når lagring av bevis feiler") {
            val melding = oppsett.melding(gyldigMelding)
            val feil = IllegalStateException("Bevistabellen er ikke tilgjengelig")
            every { oppsett.service.lagreTrekkvedtakBevis(any(), any()) } throws feil

            shouldThrow<IllegalStateException> { oppsett.leverMelding(melding) } shouldBe feil

            verify(exactly = 0) { oppsett.service.lagEllerOppdaterTrekkvedtak(any(), any()) }
            verify(exactly = 0) { oppsett.service.registrerFeiletLagring(any(), any()) }
            oppsett.mq.events shouldBe listOf(TransactionalTestMQ.Event.Rollback)
            oppsett.bekreftMetrikker(suksesser = 0, feil = 0)
        }

        test("kaster exception og ruller tilbake mottaket når sending til BOQ feiler") {
            val meldingsinnhold = "ugyldig JSON"
            val melding = oppsett.melding(meldingsinnhold)
            val feil = JMSRuntimeException("Feilkøen er ikke tilgjengelig")
            oppsett.mq.sendFailure = feil

            shouldThrow<JMSRuntimeException> { oppsett.leverMelding(melding) } shouldBe feil

            verifyOrder {
                oppsett.service.lagreTrekkvedtakBevis(meldingsinnhold, "ID:incoming")
                oppsett.mqObservator.onEvent(TransactionalTestMQ.Event.SendAttempt("test.error", meldingsinnhold))
                oppsett.mqObservator.onEvent(TransactionalTestMQ.Event.Rollback)
            }
            oppsett.mq.events shouldBe
                listOf(
                    TransactionalTestMQ.Event.SendAttempt("test.error", meldingsinnhold),
                    TransactionalTestMQ.Event.Rollback,
                )
            verify(exactly = 0) { melding.acknowledge() }
            verify(exactly = 1) { oppsett.service.lagreTrekkvedtakBevis(meldingsinnhold, "ID:incoming") }
            verify(exactly = 0) { oppsett.service.lagEllerOppdaterTrekkvedtak(any(), any()) }
            verify(exactly = 1) { oppsett.service.registrerFeiletLagring(42L, "Ugyldig JSON eller ugyldig meldingsformat.") }
            oppsett.bekreftMetrikker(suksesser = 0, feil = 0)
        }

        test("ruller tilbake mottaket når meldingsinnholdet ikke kan leses") {
            val melding = oppsett.melding(gyldigMelding)
            val feil = JMSException("Kan ikke lese meldingsinnholdet")
            every { melding.getBody(String::class.java) } throws feil

            shouldThrow<JMSException> { oppsett.leverMelding(melding) } shouldBe feil

            verify(exactly = 0) { oppsett.service.lagreTrekkvedtakBevis(any(), any()) }
            verify(exactly = 0) { oppsett.service.lagEllerOppdaterTrekkvedtak(any(), any()) }
            verify(exactly = 0) { oppsett.service.registrerFeiletLagring(any(), any()) }
            oppsett.mq.events shouldBe listOf(TransactionalTestMQ.Event.Rollback)
            oppsett.bekreftMetrikker(suksesser = 0, feil = 0)
        }

        test("forsøker rollback når commit av mottakstransaksjonen feiler") {
            val melding = oppsett.melding("ugyldig JSON")
            val feil = JMSRuntimeException("Commit feilet")
            oppsett.mq.commitFailure = feil

            shouldThrow<JMSRuntimeException> { oppsett.leverMelding(melding) } shouldBe feil

            oppsett.mq.events shouldBe
                listOf(
                    TransactionalTestMQ.Event.SendAttempt("test.error", "ugyldig JSON"),
                    TransactionalTestMQ.Event.CommitAttempt,
                    TransactionalTestMQ.Event.Rollback,
                )
        }

        test("ruller tilbake meldinger uten JMS-meldings-ID") {
            val melding = oppsett.melding(gyldigMelding)
            every { melding.jmsMessageID } returns null

            shouldThrow<IllegalStateException> { oppsett.leverMelding(melding) }

            verify(exactly = 0) { oppsett.service.lagreTrekkvedtakBevis(any(), any()) }
            verify(exactly = 0) { oppsett.service.lagEllerOppdaterTrekkvedtak(any(), any()) }
            verify(exactly = 0) { oppsett.service.registrerFeiletLagring(any(), any()) }
            oppsett.mq.events shouldBe listOf(TransactionalTestMQ.Event.Rollback)
            oppsett.bekreftMetrikker(suksesser = 0, feil = 0)
        }
    })

internal class TrekkConsumerIntegrasjonTest :
    FunSpec({
        extensions(PostgresListener)

        test("bevis uten behandlingsresultat har ukjent lagringsstatus") {
            val datakilde = PostgresListener.dataSource
            val service = TrekkService(datakilde)

            val bevisId = service.lagreTrekkvedtakBevis(gyldigMelding, "ID:incoming")

            datakilde.hentLagringsresultat() shouldBe (null to null)
            service.registrerFeiletLagring(bevisId, "Databasefeil (SQLSTATE 40001).")
            service.lagreTrekkvedtakBevis(gyldigMelding, "ID:incoming") shouldBe bevisId
            datakilde.hentLagringsresultat() shouldBe (false to "Databasefeil (SQLSTATE 40001).")
        }

        test("avviser feilregistrering for et bevis som ikke finnes") {
            val service = TrekkService(PostgresListener.dataSource)

            shouldThrow<IllegalStateException> {
                service.registrerFeiletLagring(-1L, "Databasefeil (SQLSTATE 40001).")
            }
        }

        test("ruller tilbake delvis lagring før nytt forsøk og gjenbruker beviset") {
            val datakilde = PostgresListener.dataSource
            val ektePeriodeRepository = TrekkperiodeRepository()
            val periodeRepository = mockk<TrekkperiodeRepository>()
            var innsettingsforsoek = 0
            every { periodeRepository.insertTrekkperiode(any(), any()) } answers {
                val id = ektePeriodeRepository.insertTrekkperiode(firstArg(), secondArg())
                if (++innsettingsforsoek == 1) throw SQLException("Transaksjonen må prøves på nytt", "40001")
                id
            }
            val oppsett = ConsumerFixture(TrekkService(datakilde, trekkperiodeRepository = periodeRepository))

            oppsett.consumer.use {
                oppsett.leverMelding(oppsett.melding(gyldigMelding))

                innsettingsforsoek shouldBe 2
                oppsett.ventetider shouldBe listOf(1_000L)
                datakilde.hentLagringsresultat() shouldBe (true to null)
                val vedtak =
                    datakilde
                        .transaction(readOnly = true) { TrekkvedtakRepository().findByEksternTrekkId(42L, it) }
                        .shouldNotBeNull()
                vedtak.trekkperioder.single().sats shouldBe BigDecimal("100.00")
                vedtak.fagomraader.single().fagomraadeKode shouldBe "AAP"
                datakilde.transaction(readOnly = true) { tx ->
                    listOf("trekkvedtak", "trekkperiode", "trekk_i_fagomraade", "trekkvedtak_historikk").forEach { tabell ->
                        tx.createQuery("SELECT COUNT(*) FROM $tabell").mapTo(Int::class.java).one() shouldBe 1
                    }
                    tx
                        .createQuery("SELECT trekkvedtak_id FROM trekkvedtak_historikk")
                        .mapTo(Long::class.javaObjectType)
                        .one() shouldBe vedtak.id.shouldNotBeNull().id
                }
                oppsett.mq.events shouldBe listOf(TransactionalTestMQ.Event.CommitAttempt)
                oppsett.bekreftMetrikker(suksesser = 1, feil = 0)
            }
        }

        listOf("40001", "22003").forEach { sqlState ->
            test("lagrer feilstatus etter rollback ved SQLSTATE $sqlState og fjerner feilen ved vellykket gjenlevering") {
                val datakilde = PostgresListener.dataSource
                val ektePeriodeRepository = TrekkperiodeRepository()
                val periodeRepository = mockk<TrekkperiodeRepository>()
                val feil = SQLException("Sensitive verdier som ikke skal lagres i feilmeldingen", sqlState)
                every { periodeRepository.insertTrekkperiode(any(), any()) } answers {
                    datakilde.hentLagringsresultat() shouldBe (null to null)
                    ektePeriodeRepository.insertTrekkperiode(firstArg(), secondArg())
                    throw feil
                }
                val oppsett = ConsumerFixture(TrekkService(datakilde, trekkperiodeRepository = periodeRepository))
                oppsett.consumer.use {
                    val melding = oppsett.melding(gyldigMelding)
                    if (sqlState == "22003") {
                        oppsett.leverMelding(melding)
                        oppsett.bekreftVideresending(gyldigMelding)
                    } else {
                        shouldThrow<SQLException> { oppsett.leverMelding(melding) } shouldBe feil
                        oppsett.mq.events shouldBe listOf(TransactionalTestMQ.Event.Rollback)
                    }

                    verify(exactly = if (sqlState == "40001") 3 else 1) { periodeRepository.insertTrekkperiode(any(), any()) }
                    datakilde.hentLagringsresultat() shouldBe (false to "Databasefeil (SQLSTATE $sqlState).")
                    datakilde.transaction(readOnly = true) { tx ->
                        listOf("trekkvedtak", "trekkperiode", "trekk_i_fagomraade").forEach { tabell ->
                            tx.createQuery("SELECT COUNT(*) FROM $tabell").mapTo(Int::class.java).one() shouldBe 0
                        }
                        tx.createQuery("SELECT trekkvedtak_id FROM trekkvedtak_historikk").mapTo(Long::class.javaObjectType).one() shouldBe null
                    }

                    every { periodeRepository.insertTrekkperiode(any(), any()) } answers {
                        ektePeriodeRepository.insertTrekkperiode(firstArg(), secondArg())
                    }
                    oppsett.leverMelding(melding)

                    datakilde.hentLagringsresultat() shouldBe (true to null)
                    datakilde.transaction(readOnly = true) { tx ->
                        tx.createQuery("SELECT COUNT(*) FROM trekkvedtak_historikk").mapTo(Int::class.java).one() shouldBe 1
                        tx
                            .createQuery("SELECT trekkvedtak_id FROM trekkvedtak_historikk")
                            .mapTo(Long::class.javaObjectType)
                            .one()
                            .shouldNotBeNull()
                    }
                }
            }
        }

        test("lagrer melding med ukjente felt på alle nivåer") {
            val datakilde = PostgresListener.dataSource
            val oppsett = ConsumerFixture(TrekkService(datakilde))
            val innhold = meldingMedUkjenteFelt
            oppsett.consumer.use {
                oppsett.leverMelding(oppsett.melding(innhold))

                datakilde.hentLagringsresultat() shouldBe (true to null)
                val vedtak = datakilde.transaction(readOnly = true) { TrekkvedtakRepository().findByEksternTrekkId(1234L, it) }.shouldNotBeNull()
                vedtak.trekkstatus shouldBe Trekkstatus.LOPE
                vedtak.gyldigTom shouldBe LocalDate.of(9999, 12, 31)
                vedtak.trekkperioder.single().let { lagretPeriode ->
                    lagretPeriode.datoTom shouldBe LocalDate.of(9999, 12, 31)
                    lagretPeriode.sats shouldBe BigDecimal("3000.00")
                    lagretPeriode.satstype shouldBe SatsType.M
                }
                vedtak.fagomraader.single().fagomraadeKode shouldBe "AAP"
                datakilde.transaction(readOnly = true) { tx ->
                    tx
                        .createQuery("SELECT trekkvedtak, trekkvedtak_id FROM trekkvedtak_historikk")
                        .map { resultSet, _ ->
                            resultSet.getString("trekkvedtak") to resultSet.getObject("trekkvedtak_id", Long::class.javaObjectType)
                        }.one() shouldBe (innhold to vedtak.id.shouldNotBeNull().id)
                }
                oppsett.mq.events shouldBe listOf(TransactionalTestMQ.Event.CommitAttempt)
                oppsett.bekreftMetrikker(suksesser = 1, feil = 0)
            }
        }

        val trekk = requireNotNull(Json.decodeFromString<TrekkDTO>(gyldigMelding).trekk)
        val periode = trekk.perioder.periode.single()
        val fagomraade = trekk.fagomraader.fagomraade.single()
        listOf(
            "tomt trekkalternativprefiks" to trekk.copy(kodeTrekkAlternativ = "   M"),
            "dupliserte periodestarter" to trekk.copy(perioder = Perioder(listOf(periode, periode.copy(periodeTomDato = periode.periodeFomDato.plusDays(1))))),
            "dupliserte fagområdekoder" to trekk.copy(fagomraader = Fagomraader(listOf(fagomraade, fagomraade.copy(feilRegFagomraade = "J")))),
        ).forEach { (beskrivelse, ugyldigTrekk) ->
            test("sender melding med $beskrivelse til BOQ uten å lagre vedtak") {
                val datakilde = PostgresListener.dataSource
                val oppsett = ConsumerFixture(TrekkService(datakilde))
                val innhold = Json.encodeToString(TrekkDTO(ugyldigTrekk))
                oppsett.consumer.use {
                    oppsett.leverMelding(oppsett.melding(innhold))

                    datakilde.hentLagringsresultat() shouldBe (false to "Trekkdata mangler eller er ugyldige.")
                    datakilde.transaction(readOnly = false) { tx ->
                        tx
                            .createQuery("SELECT trekkvedtak, trekkvedtak_id FROM trekkvedtak_historikk")
                            .map { resultSet, _ ->
                                resultSet.getString("trekkvedtak") to
                                    resultSet.getObject("trekkvedtak_id", Long::class.javaObjectType)
                            }.one() shouldBe (innhold to null)
                        listOf("trekkvedtak", "trekkperiode", "trekk_i_fagomraade").forEach { tabell ->
                            tx
                                .createQuery("SELECT COUNT(*) AS antall FROM $tabell")
                                .map { resultSet, _ -> resultSet.getInt("antall") }
                                .one() shouldBe 0
                        }
                    }
                    oppsett.bekreftVideresending(innhold)
                    oppsett.bekreftMetrikker(suksesser = 0, feil = 1)
                }
            }
        }

        test("gjenlevering etter MQ-feil behandler vedtaket på nytt uten å duplisere beviset") {
            val datakilde = PostgresListener.dataSource
            val oppsett = ConsumerFixture(TrekkService(datakilde))
            oppsett.consumer.use {
                val melding = oppsett.melding(gyldigMelding)
                oppsett.mq.commitFailure = JMSRuntimeException("Commit feilet")

                shouldThrow<JMSRuntimeException> { oppsett.leverMelding(melding) }
                datakilde.hentLagringsresultat() shouldBe (true to null)
                val lagret = datakilde.transaction(readOnly = false) { TrekkvedtakRepository().findByEksternTrekkId(42L, it) }.shouldNotBeNull()
                lagret.trekkperioder.single().sats shouldBe BigDecimal("100.00")
                lagret.fagomraader.single().fagomraadeKode shouldBe "AAP"
                oppsett.mq.commitFailure = null

                oppsett.leverMelding(melding)

                datakilde.hentLagringsresultat() shouldBe (true to null)
                val behandletVedtak = datakilde.transaction(readOnly = false) { TrekkvedtakRepository().findByEksternTrekkId(42L, it) }.shouldNotBeNull()
                behandletVedtak.mottatt.shouldNotBeNull().isAfter(lagret.mottatt.shouldNotBeNull()) shouldBe true
                behandletVedtak.copy(mottatt = lagret.mottatt) shouldBe lagret
                datakilde.transaction(readOnly = false) { transaksjon ->
                    transaksjon
                        .createQuery("SELECT COUNT(*) AS antall FROM trekkvedtak_historikk")
                        .map { resultSet, _ -> resultSet.getInt("antall") }
                        .one()
                } shouldBe 1
                oppsett.mq.events
                    .filterIsInstance<TransactionalTestMQ.Event.CommitAttempt>()
                    .size shouldBe 2
                oppsett.mq.events
                    .filterIsInstance<TransactionalTestMQ.Event.Rollback>()
                    .size shouldBe 1
                oppsett.mq.events
                    .filterIsInstance<TransactionalTestMQ.Event.SendAttempt>()
                    .size shouldBe 0
            }
        }

        test("lagrer bevis for ugyldig JSON uten å opprette trekkvedtak") {
            val datakilde = PostgresListener.dataSource
            val oppsett = ConsumerFixture(TrekkService(datakilde))
            val innhold = "ugyldig JSON"
            oppsett.consumer.use {
                oppsett.leverMelding(oppsett.melding(innhold))

                datakilde.hentLagringsresultat() shouldBe (false to "Ugyldig JSON eller ugyldig meldingsformat.")
                datakilde.transaction(readOnly = false) { transaksjon ->
                    transaksjon
                        .createQuery("SELECT trekkvedtak, jms_melding_id FROM trekkvedtak_historikk")
                        .map { resultSet, _ -> resultSet.getString("trekkvedtak") to resultSet.getString("jms_melding_id") }
                        .one() shouldBe (innhold to "ID:incoming")
                    transaksjon
                        .createQuery("SELECT COUNT(*) AS antall FROM trekkvedtak")
                        .map { resultSet, _ -> resultSet.getInt("antall") }
                        .one() shouldBe 0
                }
                oppsett.bekreftVideresending(innhold)
                oppsett.bekreftMetrikker(suksesser = 0, feil = 1)
            }
        }
    })

private fun DataSource.hentLagringsresultat(): Pair<Boolean?, String?> =
    transaction(readOnly = true) { tx ->
        tx
            .createQuery("SELECT lagring_ok, feilmelding FROM trekkvedtak_historikk")
            .map { resultSet, _ ->
                resultSet.getObject("lagring_ok", Boolean::class.javaObjectType) to resultSet.getString("feilmelding")
            }.one()
    }

private class ConsumerFixture(
    service: TrekkService? = null,
) {
    val service = service ?: mockk<TrekkService>()
    val mqObservator = mockk<TransactionalTestMQ.EventObserver>(relaxed = true)
    val mq = TransactionalTestMQ(mqObservator)
    val boq = MQQueue("test.error")
    val ventetider = mutableListOf<Long>()
    var ventefeil: InterruptedException? = null
    val consumer: TrekkConsumer
    private val suksesserFoer = Metrics.trekkOkCounter.get()
    private val feilFoer = Metrics.trekkFeiletCounter.get()

    init {
        val lytterkoe = MQQueue("test.incoming")
        if (service == null) {
            every { this@ConsumerFixture.service.lagreTrekkvedtakBevis(any(), any()) } returns 42L
            every { this@ConsumerFixture.service.lagEllerOppdaterTrekkvedtak(any(), any()) } just Runs
            every { this@ConsumerFixture.service.registrerFeiletLagring(any(), any()) } just Runs
        }
        consumer =
            TrekkConsumer(this.service, mq, lytterkoe, boq) { ventetid ->
                ventetider.add(ventetid)
                ventefeil?.let { throw it }
            }
    }

    fun melding(innhold: String): TextMessage =
        mockk<TextMessage>(relaxed = true) {
            every { getBody(String::class.java) } returns innhold
            every { jmsMessageID } returns "ID:incoming"
        }

    fun leverMelding(melding: TextMessage) {
        mq.deliver(melding)
    }

    fun bekreftVideresending(innhold: String) {
        mq.events shouldBe
            listOf(
                TransactionalTestMQ.Event.SendAttempt(boq.baseQueueName, innhold),
                TransactionalTestMQ.Event.CommitAttempt,
            )
    }

    fun bekreftMetrikker(
        suksesser: Int,
        feil: Int,
    ) {
        Metrics.trekkOkCounter.get() shouldBe suksesserFoer + suksesser
        Metrics.trekkFeiletCounter.get() shouldBe feilFoer + feil
    }
}

private val gyldigMelding =
    """
    {
      "trekk": {
        "trekkvedtakId": 42,
        "kodeTrekktype": "TEST",
        "debitorId": "testDebitor",
        "kodeTrekkAlternativ": "LOPM",
        "brukerId": "testUser",
        "tidsPktReg": "2026-11-27T12:00:00",
        "fagomraader": {
          "fagomraade": [{
            "kodeFagomraade": "AAP",
            "feilRegFagomraade": "N",
            "tidsPktRegFagomraade": "2026-11-27T12:00:00"
          }]
        },
        "perioder": {
          "periode": [{
            "periodeFomDato": "2026-11-01",
            "sats": 100.00,
            "feilRegPeriode": "N",
            "brukerIdPeriode": "periodebruker",
            "tidsPktRegPeriode": "2026-11-27T12:00:00"
          }]
        }
      }
    }
    """.trimIndent()

private val meldingMedUkjenteFelt =
    """
    {
      "ukjentRotfelt": "verdi",
      "trekk": {
        "trekkvedtakId": 1234,
        "ukjentTrekkfelt": {"verdi": true},
        "kodeTrekktype": "TRK1",
        "kreditorIdTss": "00000000001",
        "debitorId": "00000000002",
        "kodeTrekkAlternativ": "LOPM",
        "datoPriFom": "2026-12-10",
        "datoGyldigTom": "9999-12-31",
        "trekkstatus": "LOPE",
        "enhet": "9999",
        "kilde": "OB04",
        "brukerId": "testbruker",
        "tidsPktReg": "2026-12-10T12:00:00.123",
        "perioder": {
          "ukjentPerioderfelt": false,
          "periode": [{
            "periodeFomDato": "2026-09-01",
            "ukjentPeriodefelt": null,
            "lopenrPeriode": 9999,
            "periodeTomDato": "9999-12-31",
            "sats": 3000.00,
            "feilRegPeriode": "N",
            "brukerIdPeriode": "testbruker",
            "tidsPktRegPeriode": "2026-12-10T12:00:01.234"
          }]
        },
        "fagomraader": {
          "ukjentFagomraaderfelt": [1, 2],
          "fagomraade": [{
            "kodeFagomraade": "AAP",
            "lopenrFagomraade": 9999,
            "feilRegFagomraade": "N",
            "tidsPktRegFagomraade": "2026-12-10T12:00:02.345"
          }]
        }
      }
    }
    """.trimIndent()
