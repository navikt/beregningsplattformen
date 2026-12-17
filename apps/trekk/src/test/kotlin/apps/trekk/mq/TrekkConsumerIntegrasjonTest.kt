package apps.trekk.mq

import java.math.BigDecimal
import java.sql.SQLException
import java.time.LocalDate
import javax.sql.DataSource

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

import apps.trekk.TrekkService
import apps.trekk.domain.SatsType
import apps.trekk.domain.Trekkstatus
import apps.trekk.dto.TrekkDTO
import apps.trekk.listener.PostgresListener
import apps.trekk.repository.TrekkperiodeRepository
import apps.trekk.repository.TrekkvedtakRepository
import apps.trekk.utils.SqlUtils.transaction
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeSameInstanceAs
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import jakarta.jms.JMSRuntimeException
import libs.mq.TransactionalTestMQ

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

        test("lagrer feilstatus etter rollback og fjerner feilen ved vellykket gjenlevering") {
            val datakilde = PostgresListener.dataSource
            val ektePeriodeRepository = TrekkperiodeRepository()
            val periodeRepository = mockk<TrekkperiodeRepository>()
            val feil = SQLException("Sensitive verdier som ikke skal lagres i feilmeldingen", "22003")
            every { periodeRepository.insertTrekkperiode(any(), any()) } answers {
                datakilde.hentLagringsresultat() shouldBe (null to null)
                ektePeriodeRepository.insertTrekkperiode(firstArg(), secondArg())
                throw feil
            }
            val oppsett = ConsumerFixture(TrekkService(datakilde, trekkperiodeRepository = periodeRepository))
            oppsett.consumer.use {
                val melding = oppsett.melding(gyldigMelding)
                shouldThrow<SQLException> { oppsett.leverMelding(melding) } shouldBeSameInstanceAs feil
                oppsett.mq.events shouldBe listOf(TransactionalTestMQ.Event.Rollback)

                verify(exactly = 1) { periodeRepository.insertTrekkperiode(any(), any()) }
                oppsett.bekreftMetrikker(suksesser = 0, feil = 1)
                datakilde.hentLagringsresultat() shouldBe (false to "Databasefeil (SQLSTATE 22003).")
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
                oppsett.mq.events shouldBe listOf(TransactionalTestMQ.Event.Rollback, TransactionalTestMQ.Event.CommitAttempt)
                oppsett.bekreftMetrikker(suksesser = 1, feil = 1)
                datakilde.transaction(readOnly = true) { tx ->
                    listOf("trekkvedtak", "trekkperiode", "trekk_i_fagomraade", "trekkvedtak_historikk").forEach { tabell ->
                        tx.createQuery("SELECT COUNT(*) FROM $tabell").mapTo(Int::class.java).one() shouldBe 1
                    }
                    tx
                        .createQuery("SELECT trekkvedtak_id FROM trekkvedtak_historikk")
                        .mapTo(Long::class.javaObjectType)
                        .one()
                        .shouldNotBeNull()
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

        test("ruller tilbake når tjenesten avviser trekkdata etter dekoding") {
            val datakilde = PostgresListener.dataSource
            val oppsett = ConsumerFixture(TrekkService(datakilde))
            val trekk = requireNotNull(Json.decodeFromString<TrekkDTO>(gyldigMelding).trekk)
            val innhold = Json.encodeToString(TrekkDTO(trekk.copy(kodeTrekkAlternativ = "   M")))
            oppsett.consumer.use {
                shouldThrow<IllegalArgumentException> { oppsett.leverMelding(oppsett.melding(innhold)) }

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
                oppsett.mq.events shouldBe listOf(TransactionalTestMQ.Event.Rollback)
                oppsett.bekreftMetrikker(suksesser = 0, feil = 1)
            }
        }

        test("gjenlevering etter MQ-feil behandler vedtaket på nytt uten å duplisere beviset") {
            val datakilde = PostgresListener.dataSource
            val oppsett = ConsumerFixture(TrekkService(datakilde))
            oppsett.consumer.use {
                val melding = oppsett.melding(gyldigMelding)
                val feil = JMSRuntimeException("Commit feilet")
                oppsett.mq.commitFailure = feil

                shouldThrow<JMSRuntimeException> { oppsett.leverMelding(melding) } shouldBeSameInstanceAs feil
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
                oppsett.mq.events shouldBe
                    listOf(
                        TransactionalTestMQ.Event.CommitAttempt,
                        TransactionalTestMQ.Event.Rollback,
                        TransactionalTestMQ.Event.CommitAttempt,
                    )
            }
        }

        test("lagrer bevis for ugyldig JSON uten å opprette trekkvedtak") {
            val datakilde = PostgresListener.dataSource
            val oppsett = ConsumerFixture(TrekkService(datakilde))
            val innhold = "ugyldig JSON"
            oppsett.consumer.use {
                shouldThrow<SerializationException> { oppsett.leverMelding(oppsett.melding(innhold)) }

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
                oppsett.mq.events shouldBe listOf(TransactionalTestMQ.Event.Rollback)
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
