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
import io.mockk.verify
import io.mockk.verifyOrder
import jakarta.jms.JMSException
import jakarta.jms.JMSRuntimeException
import jakarta.jms.TextMessage
import libs.mq.TransactionalTestMQ

import no.nav.utbetaling.beregning.trekk.Metrics
import no.nav.utbetaling.beregning.trekk.TrekkService
import no.nav.utbetaling.beregning.trekk.domain.SatsType
import no.nav.utbetaling.beregning.trekk.domain.Trekkstatus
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
                oppsett.mqObservator.onEvent(TransactionalTestMQ.Event.CommitAttempt)
            }
            verify(exactly = 1) { oppsett.service.lagreTrekkvedtakBevis(gyldigMelding, "ID:incoming") }
            verify(exactly = 1) { oppsett.service.lagEllerOppdaterTrekkvedtak(forventet, 42L) }
            verify(exactly = 1) { oppsett.service.lagEllerOppdaterTrekkvedtak(any(), any()) }
            oppsett.mq.events shouldBe listOf(TransactionalTestMQ.Event.CommitAttempt)
            verify(exactly = 0) { melding.acknowledge() }
            oppsett.bekreftMetrikker(suksesser = 1, feil = 0)
        }

        listOf(
            "ugyldig JSON" to "ugyldig json",
            "melding uten trekkfelt" to "{}",
            "melding med null i trekkfeltet" to """{"trekk":null}""",
            "melding uten obligatoriske trekkfeltverdier" to """{"trekk":{}}""",
            "feil type på kjent felt" to
                gyldigMelding.replace(
                    "\"trekkvedtakId\": 42,",
                    "\"trekkvedtakId\": {},",
                ),
            "melding uten obligatorisk felt" to gyldigMelding.replace("\"kodeTrekktype\": \"TEST\",", ""),
        ).forEach { (beskrivelse, innhold) ->
            test("$beskrivelse sendes til BOQ i samme transaksjon som mottaket") {
                val melding = oppsett.melding(innhold)

                oppsett.leverMelding(melding)

                verifyOrder {
                    oppsett.service.lagreTrekkvedtakBevis(innhold, "ID:incoming")
                    oppsett.mqObservator.onEvent(TransactionalTestMQ.Event.SendAttempt("test.error", innhold))
                    oppsett.mqObservator.onEvent(TransactionalTestMQ.Event.CommitAttempt)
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
            test("sender $beskrivelse til BOQ med originalt meldingsinnhold") {
                val melding = oppsett.melding(gyldigMelding)
                every { oppsett.service.lagEllerOppdaterTrekkvedtak(any(), any()) } throws feil

                oppsett.leverMelding(melding)

                verifyOrder {
                    oppsett.service.lagreTrekkvedtakBevis(gyldigMelding, "ID:incoming")
                    oppsett.service.lagEllerOppdaterTrekkvedtak(any(), 42L)
                    oppsett.mqObservator.onEvent(TransactionalTestMQ.Event.SendAttempt("test.error", gyldigMelding))
                    oppsett.mqObservator.onEvent(TransactionalTestMQ.Event.CommitAttempt)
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
            test("ruller tilbake mottaket ved $beskrivelse uten å sende til BOQ") {
                val melding = oppsett.melding(gyldigMelding)
                every { oppsett.service.lagEllerOppdaterTrekkvedtak(any(), any()) } throws feil

                shouldThrow<Exception> { oppsett.leverMelding(melding) } shouldBe feil

                verifyOrder {
                    oppsett.service.lagreTrekkvedtakBevis(gyldigMelding, "ID:incoming")
                    oppsett.service.lagEllerOppdaterTrekkvedtak(any(), 42L)
                    oppsett.mqObservator.onEvent(TransactionalTestMQ.Event.Rollback)
                }
                verify(exactly = 1) { oppsett.service.lagreTrekkvedtakBevis(gyldigMelding, "ID:incoming") }
                verify(exactly = 1) { oppsett.service.lagEllerOppdaterTrekkvedtak(any(), 42L) }
                oppsett.mq.events shouldBe listOf(TransactionalTestMQ.Event.Rollback)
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
            oppsett.bekreftMetrikker(suksesser = 0, feil = 0)
        }

        test("ruller tilbake mottaket når meldingsinnholdet ikke kan leses") {
            val melding = oppsett.melding(gyldigMelding)
            val feil = JMSException("Kan ikke lese meldingsinnholdet")
            every { melding.getBody(String::class.java) } throws feil

            shouldThrow<JMSException> { oppsett.leverMelding(melding) } shouldBe feil

            verify(exactly = 0) { oppsett.service.lagreTrekkvedtakBevis(any(), any()) }
            verify(exactly = 0) { oppsett.service.lagEllerOppdaterTrekkvedtak(any(), any()) }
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
            oppsett.mq.events shouldBe listOf(TransactionalTestMQ.Event.Rollback)
            oppsett.bekreftMetrikker(suksesser = 0, feil = 0)
        }
    })

internal class TrekkConsumerIntegrasjonTest :
    FunSpec({
        extensions(PostgresListener)

        test("lagrer melding med ukjente felt på alle nivåer") {
            val datakilde = PostgresListener.dataSource
            val oppsett = ConsumerFixture(TrekkService(datakilde))
            val innhold = meldingMedUkjenteFelt
            oppsett.consumer.use {
                oppsett.leverMelding(oppsett.melding(innhold))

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
                val lagret = datakilde.transaction(readOnly = false) { TrekkvedtakRepository().findByEksternTrekkId(42L, it) }.shouldNotBeNull()
                lagret.trekkperioder.single().sats shouldBe BigDecimal("100.00")
                lagret.fagomraader.single().fagomraadeKode shouldBe "AAP"
                oppsett.mq.commitFailure = null

                oppsett.leverMelding(melding)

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

private class ConsumerFixture(
    service: TrekkService? = null,
) {
    val service = service ?: mockk<TrekkService>()
    val mqObservator = mockk<TransactionalTestMQ.EventObserver>(relaxed = true)
    val mq = TransactionalTestMQ(mqObservator)
    val boq = MQQueue("test.error")
    val consumer: TrekkConsumer
    private val suksesserFoer = Metrics.trekkOkCounter.get()
    private val feilFoer = Metrics.trekkFeiletCounter.get()

    init {
        val lytterkoe = MQQueue("test.incoming")
        if (service == null) {
            every { this@ConsumerFixture.service.lagreTrekkvedtakBevis(any(), any()) } returns 42L
            every { this@ConsumerFixture.service.lagEllerOppdaterTrekkvedtak(any(), any()) } just Runs
        }
        consumer = TrekkConsumer(this.service, mq, lytterkoe, boq)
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
