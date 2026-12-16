package apps.trekk.mq

import java.time.Duration
import javax.sql.DataSource

import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.SerializationException

import apps.trekk.Metrics
import apps.trekk.TrekkService
import apps.trekk.jobb.BehandleTrekkmeldingJobb
import apps.trekk.listener.PostgresListener
import apps.trekk.repository.TrekkvedtakRepository
import apps.trekk.utils.SqlUtils.transaction
import com.ibm.mq.jakarta.jms.MQQueue
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import jakarta.jms.JMSException
import jakarta.jms.JMSRuntimeException
import jakarta.jms.TextMessage
import libs.mq.TransactionalTestMQ
import org.postgresql.util.PSQLException

import no.nav.beregning.jobb.Jobbinput
import no.nav.beregning.jobb.Jobbmotor
import no.nav.beregning.jobb.Jobbregister

internal class TrekkConsumerTest :
    FunSpec({
        extensions(PostgresListener)
        val datakilde = PostgresListener.dataSource
        val service = TrekkService(datakilde)
        val jobbtype = BehandleTrekkmeldingJobb(service)

        test("committer bevis og jobb i databasen før MQ kvitteres") {
            val mq =
                TransactionalTestMQ { event ->
                    if (event == TransactionalTestMQ.Event.CommitAttempt) {
                        datakilde.antall("trekkvedtak_historikk") shouldBe 1
                        datakilde.antall("jobb") shouldBe 1
                        datakilde.antall("trekkvedtak") shouldBe 0
                    }
                }
            TrekkConsumer(service, mq, MQQueue("test.incoming")).use {
                mq.deliver(melding(gyldigMelding))
            }
            mq.events shouldBe listOf(TransactionalTestMQ.Event.CommitAttempt)

            val jobbinput = datakilde.lesJobbinput()
            jobbinput.payload shouldBe "1"
            datakilde.transaction(readOnly = false) { jobbtype.konstruer().utfor(jobbinput, it) }
            val vedtak = datakilde.transaction(readOnly = true) { TrekkvedtakRepository().findByEksternTrekkId(42L, it) }.shouldNotBeNull()
            vedtak.trekkperioder
                .single()
                .sats
                .toPlainString() shouldBe "100.00"
            vedtak.fagomraader.single().fagomraadeKode shouldBe "AAP"

            datakilde.transaction(readOnly = false) { jobbtype.konstruer().utfor(jobbinput, it) }
            datakilde.transaction(readOnly = true) { TrekkvedtakRepository().findByEksternTrekkId(42L, it) } shouldBe vedtak
        }

        test("ruller tilbake vedtak og beviskobling når motoren ikke kan markere jobben ferdig") {
            service.lagreTrekkvedtakBevisOgJobb(gyldigMelding, "ID:rollback")
            datakilde.transaction(readOnly = false) {
                it.execute("ALTER TABLE jobb_historikk ADD CONSTRAINT avvis_ferdig CHECK (status <> 'FERDIG')")
            }
            try {
                Jobbmotor(datakilde, Jobbregister(listOf(jobbtype)), 1, 1, Duration.ofMillis(20), Duration.ofMillis(20)).use { runner ->
                    runner.start()
                    ventPå { datakilde.forsøk(1) == 1 }
                }

                datakilde.antall("trekkvedtak") shouldBe 0
                datakilde.antall("trekkperiode") shouldBe 0
                datakilde.transaction(readOnly = true) {
                    it.createQuery("SELECT trekkvedtak_id IS NULL FROM trekkvedtak_historikk").mapTo(Boolean::class.javaObjectType).one() shouldBe true
                }
            } finally {
                datakilde.transaction(readOnly = false) {
                    it.execute("ALTER TABLE jobb_historikk DROP CONSTRAINT avvis_ferdig")
                }
            }

            datakilde.transaction(readOnly = false) { it.execute("UPDATE jobb SET neste_kjoring = now() WHERE id = 1") }
            Jobbmotor(datakilde, Jobbregister(listOf(jobbtype)), 1, 1, Duration.ofMillis(20), Duration.ofMillis(20)).use { runner ->
                runner.start()
                ventPå { datakilde.antall("trekkvedtak") == 1 }
            }
            datakilde.transaction(readOnly = true) { handle ->
                handle.createQuery("SELECT status FROM jobb").mapTo(String::class.java).one() shouldBe "FERDIG"
                handle.createQuery("SELECT trekkvedtak_id IS NOT NULL FROM trekkvedtak_historikk").mapTo(Boolean::class.javaObjectType).one() shouldBe true
            }
        }

        test("ruller tilbake både bevis og jobb når første statushistorikk feiler") {
            val mq = TransactionalTestMQ()
            datakilde.transaction(readOnly = false) {
                it.execute("ALTER TABLE jobb_historikk ADD CONSTRAINT avvis_klar CHECK (status <> 'KLAR')")
            }
            try {
                TrekkConsumer(service, mq, MQQueue("test.incoming")).use {
                    shouldThrow<PSQLException> { mq.deliver(melding(gyldigMelding)) }.sqlState shouldBe "23514"
                }
                mq.events shouldBe listOf(TransactionalTestMQ.Event.Rollback)
                datakilde.antall("trekkvedtak_historikk") shouldBe 0
                datakilde.antall("jobb") shouldBe 0
            } finally {
                datakilde.transaction(readOnly = false) {
                    it.execute("ALTER TABLE jobb_historikk DROP CONSTRAINT avvis_klar")
                }
            }
        }

        test("gjenlevering etter feilet MQ-commit lager ikke nytt bevis eller ny jobb") {
            val mq = TransactionalTestMQ()
            TrekkConsumer(service, mq, MQQueue("test.incoming")).use {
                mq.commitFailure = JMSRuntimeException("Commit feilet")
                shouldThrow<JMSRuntimeException> { mq.deliver(melding(gyldigMelding)) }
                mq.commitFailure = null
                mq.deliver(melding(gyldigMelding))
            }
            mq.events shouldBe listOf(TransactionalTestMQ.Event.CommitAttempt, TransactionalTestMQ.Event.Rollback, TransactionalTestMQ.Event.CommitAttempt)
            datakilde.antall("trekkvedtak_historikk") shouldBe 1
            datakilde.antall("jobb") shouldBe 1
        }

        test("ruller tilbake mottaket hvis meldingsinnholdet ikke kan leses eller meldings-ID mangler") {
            val mq = TransactionalTestMQ()
            val uleselig = melding(gyldigMelding).also { every { it.getBody(String::class.java) } throws JMSException("00000000000") }
            TrekkConsumer(service, mq, MQQueue("test.incoming")).use {
                shouldThrow<JMSException> { mq.deliver(uleselig) }
                shouldThrow<IllegalStateException> { mq.deliver(melding(gyldigMelding, id = null)) }
            }
            mq.events shouldBe List(2) { TransactionalTestMQ.Event.Rollback }
            datakilde.antall("trekkvedtak_historikk") shouldBe 0
        }

        test("ugyldig melding venter på nytt forsøk uten å blokkere andre jobber og varsles først ved forsøksgrensen") {
            val mq = TransactionalTestMQ()
            val ugyldig = """{"trekk":"00000000000"}"""
            TrekkConsumer(service, mq, MQQueue("test.incoming")).use {
                mq.deliver(melding(ugyldig, "ID:ugyldig"))
                mq.deliver(melding(gyldigMelding, "ID:gyldig"))
            }
            mq.events shouldBe List(2) { TransactionalTestMQ.Event.CommitAttempt }

            shouldThrow<SerializationException> {
                datakilde.transaction(readOnly = false) { jobbtype.konstruer().utfor(Jobbinput(jobbtype.type, "1"), it) }
            }
            Metrics.registrerJobbmetrikker(datakilde)
            val gauge = Metrics.prometheusMeterRegistry.get("beregningsplattform_trekk_trekk_jobber_oppbrukt_forsoksgrense").gauge()

            Jobbmotor(datakilde, Jobbregister(listOf(jobbtype)), 1, 1, Duration.ofMillis(20), Duration.ofMillis(20)).use { runner ->
                runner.start()
                ventPå { datakilde.antall("trekkvedtak") == 1 }
                datakilde.forsøk(1) shouldBe 1
                gauge.value() shouldBe 0.0
                for (forsøk in 2..jobbtype.retries) {
                    datakilde.transaction(readOnly = false) { it.execute("UPDATE jobb SET neste_kjoring = now() WHERE id = 1") }
                    ventPå { datakilde.forsøk(1) == forsøk }
                }
                gauge.value() shouldBe 1.0
            }

            datakilde.transaction(readOnly = true) { handle ->
                val feilmeldinger =
                    handle
                        .createQuery("SELECT feilmelding FROM jobb_historikk WHERE status = 'FEILET'")
                        .mapTo(String::class.java)
                        .list()
                feilmeldinger.size shouldBe jobbtype.retries
                feilmeldinger.all { !it.isNullOrBlank() } shouldBe true
            }
            Metrics.prometheusMeterRegistry.remove(gauge)
        }
    })

private fun melding(
    innhold: String,
    id: String? = "ID:incoming",
): TextMessage =
    mockk<TextMessage> {
        every { getBody(String::class.java) } returns innhold
        every { jmsMessageID } returns id
    }

private fun DataSource.lesJobbinput(): Jobbinput =
    transaction(readOnly = true) { handle ->
        handle.createQuery("SELECT type, payload FROM jobb").map { rad, _ -> Jobbinput(rad.getString("type"), rad.getString("payload")) }.one()
    }

private fun DataSource.antall(tabell: String): Int = transaction(readOnly = true) { it.createQuery("SELECT COUNT(*) FROM $tabell").mapTo(Int::class.javaObjectType).one() }

private fun DataSource.forsøk(id: Long): Int =
    transaction(readOnly = true) {
        it
            .createQuery("SELECT antall_forsok FROM jobb WHERE id = :id")
            .bind("id", id)
            .mapTo(Int::class.javaObjectType)
            .one()
    }

private suspend fun ventPå(vilkår: () -> Boolean) {
    withTimeout(5_000) {
        while (!vilkår()) delay(20)
    }
}

private val gyldigMelding =
    """
    {
      "ukjentRotfelt": "verdi",
      "trekk": {
        "trekkvedtakId": 42,
        "kodeTrekktype": "TEST",
        "debitorId": "testDebitor",
        "kodeTrekkAlternativ": "LOPM",
        "brukerId": "testUser",
        "tidsPktReg": "2026-11-27T12:00:00",
        "ukjentTrekkfelt": {"verdi": true},
        "fagomraader": {
          "fagomraade": [{
            "kodeFagomraade": "AAP",
            "feilRegFagomraade": "N",
            "ukjentFagområdefelt": true,
            "tidsPktRegFagomraade": "2026-11-27T12:00:00"
          }]
        },
        "perioder": {
          "periode": [{
            "periodeFomDato": "2026-11-01",
            "sats": 100.00,
            "ukjentPeriodefelt": true,
            "feilRegPeriode": "N",
            "brukerIdPeriode": "periodebruker",
            "tidsPktRegPeriode": "2026-11-27T12:00:00"
          }]
        }
      }
    }
    """.trimIndent()
