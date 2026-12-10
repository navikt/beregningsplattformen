package no.nav.utbetaling.beregning.trekk.mq

import java.math.BigDecimal
import java.sql.SQLException
import java.time.LocalDate
import java.time.LocalDateTime

import kotlinx.serialization.json.Json

import com.ibm.mq.jakarta.jms.MQQueue
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import io.mockk.verifyOrder
import jakarta.jms.JMSConsumer
import jakarta.jms.JMSContext
import jakarta.jms.JMSException
import jakarta.jms.JMSProducer
import jakarta.jms.JMSRuntimeException
import jakarta.jms.MessageListener
import jakarta.jms.TextMessage
import libs.mq.DefaultMQ
import libs.mq.MQ
import libs.mq.MQConfig

import no.nav.utbetaling.beregning.trekk.Metrics
import no.nav.utbetaling.beregning.trekk.TrekkService
import no.nav.utbetaling.beregning.trekk.dto.Fagomraade
import no.nav.utbetaling.beregning.trekk.dto.Fagomraader
import no.nav.utbetaling.beregning.trekk.dto.Periode
import no.nav.utbetaling.beregning.trekk.dto.Perioder
import no.nav.utbetaling.beregning.trekk.dto.Trekk
import no.nav.utbetaling.beregning.trekk.dto.TrekkDTO
import no.nav.utbetaling.beregning.trekk.listener.PostgresListener
import no.nav.utbetaling.beregning.trekk.repository.TrekkvedtakRepository
import no.nav.utbetaling.beregning.trekk.utils.SqlUtils.transaction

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
                oppsett.kontekst.commit()
            }
            verify(exactly = 1) { oppsett.service.lagreTrekkvedtakBevis(gyldigMelding, "ID:incoming") }
            verify(exactly = 1) { oppsett.service.lagEllerOppdaterTrekkvedtak(forventet, 42L) }
            verify(exactly = 1) { oppsett.service.lagEllerOppdaterTrekkvedtak(any(), any()) }
            verify(exactly = 1) { oppsett.kontekst.commit() }
            verify(exactly = 0) { oppsett.kontekst.rollback() }
            verify(exactly = 0) { oppsett.kontekst.createProducer() }
            verify(exactly = 0) { melding.acknowledge() }
            oppsett.bekreftMetrikker(suksesser = 1, feil = 0)
        }

        test("behandler periode med løpenummer og committer mottakstransaksjonen") {
            val meldingMedLopenrPeriode =
                gyldigMelding.replace(
                    "\"periodeFomDato\": \"2026-11-01\",",
                    "\"periodeFomDato\": \"2026-11-01\",\n            \"lopenrPeriode\": 1,",
                )
            val melding = oppsett.melding(meldingMedLopenrPeriode)
            val forventet = requireNotNull(Json.decodeFromString<TrekkDTO>(meldingMedLopenrPeriode).trekk)

            forventet.perioder.periode
                .single()
                .lopenrPeriode shouldBe 1L
            oppsett.leverMelding(melding)

            verifyOrder {
                oppsett.service.lagreTrekkvedtakBevis(meldingMedLopenrPeriode, "ID:incoming")
                oppsett.service.lagEllerOppdaterTrekkvedtak(forventet, 42L)
                oppsett.kontekst.commit()
            }
            verify(exactly = 1) { oppsett.service.lagreTrekkvedtakBevis(meldingMedLopenrPeriode, "ID:incoming") }
            verify(exactly = 1) { oppsett.service.lagEllerOppdaterTrekkvedtak(forventet, 42L) }
            verify(exactly = 0) { oppsett.kontekst.rollback() }
            verify(exactly = 0) { oppsett.kontekst.createProducer() }
            verify(exactly = 0) { melding.acknowledge() }
            oppsett.bekreftMetrikker(suksesser = 1, feil = 0)
        }

        listOf(
            "ugyldig JSON" to "ugyldig json",
            "melding uten trekkfelt" to "{}",
            "melding med null i trekkfeltet" to """{"trekk":null}""",
            "melding uten obligatoriske trekkfeltverdier" to """{"trekk":{}}""",
        ).forEach { (beskrivelse, innhold) ->
            test("$beskrivelse sendes til feilkøen i samme transaksjon som mottaket") {
                val melding = oppsett.melding(innhold)

                oppsett.leverMelding(melding)

                verifyOrder {
                    oppsett.service.lagreTrekkvedtakBevis(innhold, "ID:incoming")
                    oppsett.kontekst.createTextMessage(innhold)
                    oppsett.produsent.send(oppsett.feilkoe, oppsett.videresendtMelding)
                    oppsett.kontekst.commit()
                }
                verify(exactly = 1) { oppsett.service.lagreTrekkvedtakBevis(innhold, "ID:incoming") }
                verify(exactly = 0) { oppsett.service.lagEllerOppdaterTrekkvedtak(any(), any()) }
                oppsett.bekreftVideresending(innhold)
                verify(exactly = 0) { melding.acknowledge() }
                oppsett.bekreftMetrikker(suksesser = 0, feil = 1)
            }
        }

        listOf(
            "valideringsfeil" to IllegalArgumentException("Ugyldig trekkstatus"),
            "SQL-datafeil med tilstand 22003" to SQLException("Beløpet er for stort", "22003"),
            "SQL-datafeil med tilstand 22001" to SQLException("Teksten er for lang", "22001"),
        ).forEach { (beskrivelse, feil) ->
            test("sender $beskrivelse til feilkøen med originalt meldingsinnhold") {
                val melding = oppsett.melding(gyldigMelding)
                every { oppsett.service.lagEllerOppdaterTrekkvedtak(any(), any()) } throws feil

                oppsett.leverMelding(melding)

                verifyOrder {
                    oppsett.service.lagreTrekkvedtakBevis(gyldigMelding, "ID:incoming")
                    oppsett.service.lagEllerOppdaterTrekkvedtak(any(), 42L)
                    oppsett.kontekst.createTextMessage(gyldigMelding)
                    oppsett.produsent.send(oppsett.feilkoe, oppsett.videresendtMelding)
                    oppsett.kontekst.commit()
                }
                verify(exactly = 1) { oppsett.service.lagreTrekkvedtakBevis(gyldigMelding, "ID:incoming") }
                verify(exactly = 1) { oppsett.service.lagEllerOppdaterTrekkvedtak(any(), 42L) }
                oppsett.bekreftVideresending(gyldigMelding)
                verify(exactly = 0) { melding.acknowledge() }
                oppsett.bekreftMetrikker(suksesser = 0, feil = 1)
            }
        }

        listOf(
            "tilkoblingsfeil" to SQLException("Databasen er ikke tilgjengelig", "08006"),
            "deadlock" to SQLException("Transaksjonen må prøves på nytt", "40P01"),
            "SQL-feil uten tilstandskode" to SQLException("Ukjent databasefeil"),
            "uventet feil i tjenesten" to IllegalStateException("En forventet rad mangler"),
        ).forEach { (beskrivelse, feil) ->
            test("ruller tilbake mottaket ved $beskrivelse uten å sende til feilkøen") {
                val melding = oppsett.melding(gyldigMelding)
                every { oppsett.service.lagEllerOppdaterTrekkvedtak(any(), any()) } throws feil

                shouldThrow<Exception> { oppsett.leverMelding(melding) } shouldBe feil

                verifyOrder {
                    oppsett.service.lagreTrekkvedtakBevis(gyldigMelding, "ID:incoming")
                    oppsett.service.lagEllerOppdaterTrekkvedtak(any(), 42L)
                    oppsett.kontekst.rollback()
                }
                verify(exactly = 1) { oppsett.service.lagreTrekkvedtakBevis(gyldigMelding, "ID:incoming") }
                verify(exactly = 1) { oppsett.service.lagEllerOppdaterTrekkvedtak(any(), 42L) }
                verify(exactly = 0) { oppsett.kontekst.createProducer() }
                verify(exactly = 0) { oppsett.kontekst.commit() }
                verify(exactly = 1) { oppsett.kontekst.rollback() }
                verify(exactly = 0) { melding.acknowledge() }
                oppsett.bekreftMetrikker(suksesser = 0, feil = 0)
            }
        }

        test("ruller tilbake mottaket når lagring av bevis feiler") {
            val melding = oppsett.melding(gyldigMelding)
            val feil = IllegalStateException("Bevistabellen er ikke tilgjengelig")
            every { oppsett.service.lagreTrekkvedtakBevis(any(), any()) } throws feil

            shouldThrow<IllegalStateException> { oppsett.leverMelding(melding) } shouldBe feil

            verify(exactly = 0) { oppsett.service.lagEllerOppdaterTrekkvedtak(any(), any()) }
            verify(exactly = 0) { oppsett.kontekst.createProducer() }
            verify(exactly = 0) { oppsett.kontekst.commit() }
            verify(exactly = 1) { oppsett.kontekst.rollback() }
            oppsett.bekreftMetrikker(suksesser = 0, feil = 0)
        }

        test("kaster exception og ruller tilbake mottaket når sending til feilkøen feiler") {
            val meldingsinnhold = "ugyldig JSON"
            val melding = oppsett.melding(meldingsinnhold)
            val feil = JMSRuntimeException("Feilkøen er ikke tilgjengelig")
            every { oppsett.produsent.send(oppsett.feilkoe, oppsett.videresendtMelding) } throws feil

            shouldThrow<JMSRuntimeException> { oppsett.leverMelding(melding) } shouldBe feil

            verify(exactly = 1) { oppsett.produsent.send(oppsett.feilkoe, oppsett.videresendtMelding) }
            verify(exactly = 0) { oppsett.kontekst.commit() }
            verify(exactly = 1) { oppsett.kontekst.rollback() }
            verify(exactly = 0) { melding.acknowledge() }
            verify(exactly = 1) { oppsett.service.lagreTrekkvedtakBevis(meldingsinnhold, "ID:incoming") }
            verify(exactly = 0) { oppsett.service.lagEllerOppdaterTrekkvedtak(any(), any()) }
            oppsett.bekreftMetrikker(suksesser = 0, feil = 0)
        }

        test("ruller tilbake mottaket når meldingsinnholdet ikke kan leses") {
            val melding = oppsett.melding(gyldigMelding)
            val feil = JMSException("Kan ikke lese meldingsinnholdet")
            every { melding.getBody(String::class.java) } throws feil

            shouldThrow<JMSException> { oppsett.leverMelding(melding) } shouldBe feil

            verify(exactly = 0) { oppsett.service.lagreTrekkvedtakBevis(any(), any()) }
            verify(exactly = 0) { oppsett.service.lagEllerOppdaterTrekkvedtak(any(), any()) }
            verify(exactly = 0) { oppsett.kontekst.createProducer() }
            verify(exactly = 0) { oppsett.kontekst.commit() }
            verify(exactly = 1) { oppsett.kontekst.rollback() }
            oppsett.bekreftMetrikker(suksesser = 0, feil = 0)
        }

        test("ruller tilbake videresendingen når commit av mottakstransaksjonen feiler") {
            val melding = oppsett.melding("ugyldig JSON")
            val feil = JMSRuntimeException("Commit feilet")
            every { oppsett.kontekst.commit() } throws feil

            shouldThrow<JMSRuntimeException> { oppsett.leverMelding(melding) } shouldBe feil

            verifyOrder {
                oppsett.produsent.send(oppsett.feilkoe, oppsett.videresendtMelding)
                oppsett.kontekst.commit()
                oppsett.kontekst.rollback()
            }
            verify(exactly = 1) { oppsett.produsent.send(oppsett.feilkoe, oppsett.videresendtMelding) }
            verify(exactly = 1) { oppsett.kontekst.commit() }
            verify(exactly = 1) { oppsett.kontekst.rollback() }
        }

        test("ruller tilbake meldinger uten JMS-meldings-ID") {
            val melding = oppsett.melding(gyldigMelding)
            every { melding.jmsMessageID } returns null

            shouldThrow<IllegalStateException> { oppsett.leverMelding(melding) }

            verify(exactly = 0) { oppsett.service.lagreTrekkvedtakBevis(any(), any()) }
            verify(exactly = 0) { oppsett.service.lagEllerOppdaterTrekkvedtak(any(), any()) }
            verify(exactly = 0) { oppsett.kontekst.createProducer() }
            verify(exactly = 0) { oppsett.kontekst.commit() }
            verify(exactly = 1) { oppsett.kontekst.rollback() }
            oppsett.bekreftMetrikker(suksesser = 0, feil = 0)
        }
    })

internal class TrekkConsumerIntegrasjonTest :
    FunSpec({
        extensions(PostgresListener)

        val trekk = requireNotNull(Json.decodeFromString<TrekkDTO>(gyldigMelding).trekk)
        val periode = trekk.perioder.periode.single()
        val fagomraade = trekk.fagomraader.fagomraade.single()
        listOf(
            "tomt trekkalternativprefiks" to trekk.copy(kodeTrekkAlternativ = "   M"),
            "dupliserte periodestarter" to trekk.copy(perioder = Perioder(listOf(periode, periode.copy(periodeTomDato = periode.periodeFomDato.plusDays(1))))),
            "dupliserte fagområdekoder" to trekk.copy(fagomraader = Fagomraader(listOf(fagomraade, fagomraade.copy(feilRegFagomraade = "J")))),
        ).forEach { (beskrivelse, ugyldigTrekk) ->
            test("sender melding med $beskrivelse til feilkøen uten å lagre vedtak") {
                val datakilde = PostgresListener.dataSource
                val oppsett = ConsumerFixture(TrekkService(datakilde))
                val innhold = Json.encodeToString(TrekkDTO(ugyldigTrekk))
                oppsett.consumer.use {
                    oppsett.leverMelding(oppsett.melding(innhold))

                    datakilde.transaction { tx ->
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
                every { oppsett.kontekst.commit() } throws JMSRuntimeException("Commit feilet")

                shouldThrow<JMSRuntimeException> { oppsett.leverMelding(melding) }
                val lagret = datakilde.transaction { TrekkvedtakRepository().findByEksternTrekkId(42L, it) }.shouldNotBeNull()
                lagret.trekkperioder.single().sats shouldBe BigDecimal("100.00")
                lagret.fagomraader.single().fagomraadeKode shouldBe "AAP"
                every { oppsett.kontekst.commit() } just Runs

                oppsett.leverMelding(melding)

                val behandletVedtak = datakilde.transaction { TrekkvedtakRepository().findByEksternTrekkId(42L, it) }.shouldNotBeNull()
                behandletVedtak.mottatt.shouldNotBeNull().isAfter(lagret.mottatt.shouldNotBeNull()) shouldBe true
                behandletVedtak.copy(mottatt = lagret.mottatt) shouldBe lagret
                datakilde.transaction { transaksjon ->
                    transaksjon
                        .createQuery("SELECT COUNT(*) AS antall FROM trekkvedtak_historikk")
                        .map { resultSet, _ -> resultSet.getInt("antall") }
                        .one()
                } shouldBe 1
                verify(exactly = 2) { oppsett.kontekst.commit() }
                verify(exactly = 1) { oppsett.kontekst.rollback() }
                verify(exactly = 0) { oppsett.kontekst.createProducer() }
            }
        }

        test("lagrer bevis for ugyldig JSON uten å opprette trekkvedtak") {
            val datakilde = PostgresListener.dataSource
            val oppsett = ConsumerFixture(TrekkService(datakilde))
            val innhold = "ugyldig JSON"
            oppsett.consumer.use {
                oppsett.leverMelding(oppsett.melding(innhold))

                datakilde.transaction { transaksjon ->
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

private class ConsumerFixture(
    service: TrekkService? = null,
) {
    val service = service ?: mockk<TrekkService>()
    val kontekst = mockk<JMSContext>(relaxed = true)
    private val jmsConsumer = mockk<JMSConsumer>(relaxed = true)
    val produsent = mockk<JMSProducer>(relaxed = true)
    val videresendtMelding = mockk<TextMessage>(relaxed = true)
    val feilkoe = MQQueue("test.error")
    private val lytter = slot<MessageListener>()
    val consumer: TrekkConsumer
    private val suksesserFoer = Metrics.trekkOkCounter.get()
    private val feilFoer = Metrics.trekkFeiletCounter.get()

    init {
        val lytterkoe = MQQueue("test.incoming")
        if (service == null) {
            every { this@ConsumerFixture.service.lagreTrekkvedtakBevis(any(), any()) } returns 42L
            every { this@ConsumerFixture.service.lagEllerOppdaterTrekkvedtak(any(), any()) } just Runs
        }
        every { kontekst.createConsumer(lytterkoe) } returns jmsConsumer
        every { jmsConsumer.messageListener = capture(lytter) } just Runs
        every { kontekst.createProducer() } returns produsent
        every { kontekst.createTextMessage(any()) } returns videresendtMelding
        every { videresendtMelding.jmsMessageID } returns "ID:forwarded"
        val transaksjoner = DefaultMQ(MQConfig("localhost", 1414, "TEST", "TEST", "", ""))
        val mq =
            object : MQ {
                override val context: JMSContext = kontekst

                override fun depth(queue: MQQueue): Int = error("Kødybde er ikke brukt av TrekkConsumer")

                override fun <T : Any> transaction(block: (JMSContext) -> T): T = error("Videresending skal bruke mottakstransaksjonen")

                override fun <T : Any> transacted(
                    ctx: JMSContext,
                    block: () -> T,
                ): T = transaksjoner.transacted(ctx, block)
            }
        consumer = TrekkConsumer(this.service, mq, lytterkoe, feilkoe)
    }

    fun melding(innhold: String): TextMessage =
        mockk<TextMessage>(relaxed = true) {
            every { getBody(String::class.java) } returns innhold
            every { jmsMessageID } returns "ID:incoming"
        }

    fun leverMelding(melding: TextMessage) {
        lytter.captured.onMessage(melding)
    }

    fun bekreftVideresending(innhold: String) {
        verify(exactly = 1) { kontekst.createTextMessage(innhold) }
        verify(exactly = 1) { produsent.send(feilkoe, videresendtMelding) }
        verify(exactly = 1) { kontekst.commit() }
        verify(exactly = 0) { kontekst.rollback() }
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
