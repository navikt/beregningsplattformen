package apps.trekk.mq

import java.math.BigDecimal
import java.sql.SQLException
import java.time.LocalDate
import java.time.LocalDateTime

import apps.trekk.Metrics
import apps.trekk.TrekkService
import apps.trekk.dto.Fagomraade
import apps.trekk.dto.Fagomraader
import apps.trekk.dto.Periode
import apps.trekk.dto.Perioder
import apps.trekk.dto.Trekk
import com.ibm.mq.jakarta.jms.MQQueue
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeSameInstanceAs
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.verify
import io.mockk.verifyOrder
import jakarta.jms.JMSException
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
            Triple("melding uten trekkfelt", "{}", "Trekkdata mangler eller er ugyldige."),
            Triple("melding uten obligatoriske trekkfeltverdier", """{"trekk":{}}""", "Ugyldig JSON eller ugyldig meldingsformat."),
        ).forEach { (beskrivelse, innhold, feilmelding) ->
            test("$beskrivelse gir rollback og registrert feilstatus") {
                val melding = oppsett.melding(innhold)

                shouldThrow<Exception> { oppsett.leverMelding(melding) }

                verifyOrder {
                    oppsett.service.lagreTrekkvedtakBevis(innhold, "ID:incoming")
                    oppsett.service.registrerFeiletLagring(42L, feilmelding)
                    oppsett.mqObservator.onEvent(TransactionalTestMQ.Event.Rollback)
                }
                verify(exactly = 1) { oppsett.service.lagreTrekkvedtakBevis(innhold, "ID:incoming") }
                verify(exactly = 0) { oppsett.service.lagEllerOppdaterTrekkvedtak(any(), any()) }
                verify(exactly = 1) { oppsett.service.registrerFeiletLagring(any(), any()) }
                oppsett.mq.events shouldBe listOf(TransactionalTestMQ.Event.Rollback)
                verify(exactly = 0) { melding.acknowledge() }
                oppsett.bekreftMetrikker(suksesser = 0, feil = 1)
            }
        }

        test("ruller tilbake mottaket når databasen er utilgjengelig ved bevislagring") {
            val feil = SQLException("Databasen er utilgjengelig", "08006")
            every { oppsett.service.lagreTrekkvedtakBevis(any(), any()) } throws feil

            shouldThrow<Exception> { oppsett.leverMelding(oppsett.melding(gyldigMelding)) } shouldBeSameInstanceAs feil

            verify(exactly = 1) { oppsett.service.lagreTrekkvedtakBevis(gyldigMelding, "ID:incoming") }
            verify(exactly = 0) { oppsett.service.lagEllerOppdaterTrekkvedtak(any(), any()) }
            verify(exactly = 0) { oppsett.service.registrerFeiletLagring(any(), any()) }
            oppsett.mq.events shouldBe listOf(TransactionalTestMQ.Event.Rollback)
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
                oppsett.mq.events shouldBe listOf(TransactionalTestMQ.Event.Rollback)
                oppsett.bekreftMetrikker(suksesser = 0, feil = 1)
            }
        }

        test("bevarer den opprinnelige feilen når databasen faller ut under vedtakslagring") {
            val feil = SQLException("Mistet forbindelsen ved lagring", "08006")
            val tidligereFeil = IllegalStateException("En tidligere feil")
            feil.addSuppressed(tidligereFeil)
            val registreringsfeil = SQLException("Databasen er utilgjengelig", "08006")
            every { oppsett.service.lagEllerOppdaterTrekkvedtak(any(), any()) } throws feil
            every { oppsett.service.registrerFeiletLagring(any(), any()) } throws registreringsfeil

            shouldThrow<Exception> { oppsett.leverMelding(oppsett.melding(gyldigMelding)) } shouldBeSameInstanceAs feil

            feil.suppressed.toList() shouldBe listOf(tidligereFeil, registreringsfeil)
            verify(exactly = 1) { oppsett.service.registrerFeiletLagring(42L, any()) }
            verify(exactly = 1) { oppsett.service.lagEllerOppdaterTrekkvedtak(any(), 42L) }
            verifyOrder {
                oppsett.service.registrerFeiletLagring(42L, any())
                oppsett.mqObservator.onEvent(TransactionalTestMQ.Event.Rollback)
            }
            oppsett.mq.events shouldBe listOf(TransactionalTestMQ.Event.Rollback)
            oppsett.bekreftMetrikker(suksesser = 0, feil = 1)
        }

        test("kaster opprinnelig feil videre når feilregistreringen kaster samme feilobjekt") {
            val feil = IllegalArgumentException("Ugyldig trekk")
            every { oppsett.service.lagEllerOppdaterTrekkvedtak(any(), any()) } throws feil
            every { oppsett.service.registrerFeiletLagring(any(), any()) } throws feil

            shouldThrow<IllegalArgumentException> { oppsett.leverMelding(oppsett.melding(gyldigMelding)) } shouldBeSameInstanceAs feil

            feil.suppressed.toList() shouldBe emptyList()
            verify(exactly = 1) { oppsett.service.lagEllerOppdaterTrekkvedtak(any(), 42L) }
            verify(exactly = 1) { oppsett.service.registrerFeiletLagring(42L, "Trekkdata mangler eller er ugyldige.") }
            oppsett.mq.events shouldBe listOf(TransactionalTestMQ.Event.Rollback)
            oppsett.bekreftMetrikker(suksesser = 0, feil = 1)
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
            oppsett.bekreftMetrikker(suksesser = 0, feil = 1)
        }

        test("ruller tilbake meldinger uten JMS-meldings-ID") {
            val melding = oppsett.melding(gyldigMelding)
            every { melding.jmsMessageID } returns null

            shouldThrow<IllegalStateException> { oppsett.leverMelding(melding) }

            verify(exactly = 0) { oppsett.service.lagreTrekkvedtakBevis(any(), any()) }
            verify(exactly = 0) { oppsett.service.lagEllerOppdaterTrekkvedtak(any(), any()) }
            verify(exactly = 0) { oppsett.service.registrerFeiletLagring(any(), any()) }
            oppsett.mq.events shouldBe listOf(TransactionalTestMQ.Event.Rollback)
            oppsett.bekreftMetrikker(suksesser = 0, feil = 1)
        }
    })

internal class ConsumerFixture(
    service: TrekkService? = null,
) {
    val service = service ?: mockk<TrekkService>()
    val mqObservator = mockk<TransactionalTestMQ.EventObserver>(relaxed = true)
    val mq = TransactionalTestMQ(mqObservator)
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
        consumer = TrekkConsumer(this.service, mq, lytterkoe)
    }

    fun melding(innhold: String): TextMessage =
        mockk<TextMessage>(relaxed = true) {
            every { getBody(String::class.java) } returns innhold
            every { jmsMessageID } returns "ID:incoming"
        }

    fun leverMelding(melding: TextMessage) {
        mq.deliver(melding)
    }

    fun bekreftMetrikker(
        suksesser: Int,
        feil: Int,
    ) {
        Metrics.trekkOkCounter.get() shouldBe suksesserFoer + suksesser
        Metrics.trekkFeiletCounter.get() shouldBe feilFoer + feil
    }
}

internal val gyldigMelding =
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
