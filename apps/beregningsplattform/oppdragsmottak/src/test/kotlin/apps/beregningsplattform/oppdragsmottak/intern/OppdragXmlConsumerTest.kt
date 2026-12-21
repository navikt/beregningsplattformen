package apps.beregningsplattform.oppdragsmottak.intern

import com.ibm.mq.jakarta.jms.MQQueue
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import jakarta.jms.TextMessage
import libs.beregningcontext.BeregningContext
import libs.beregningcontext.Outbox
import libs.mq.FakeMQ
import libs.mq.TextMessageFake
import libs.mq.TransactionalTestMQ
import libs.oppdrag.Innsending
import org.jdbi.v3.core.Handle

class OppdragXmlConsumerTest :
    FunSpec({
        val gyldigXml = requireNotNull(javaClass.getResource("/NyttOppdragDP.xml")).readText()
        val simuleringXml = gyldigXml.replace("<kodeAksjon>1</kodeAksjon>", "<kodeAksjon>3</kodeAksjon>")

        test("behandler gyldig XML uten å sende til BOQ") {
            val mq = TransactionalTestMQ()
            val behandledeOppdrag = mutableListOf<Innsending>()
            val consumer =
                OppdragXmlConsumer(
                    config = testConfig,
                    oppdragslagrer = { NoopOppdragslagrer },
                    oppdragslyttere = listOf(InternOppdragslytter { _, _, oppdrag -> behandledeOppdrag.add(oppdrag) }),
                    mqFactory = { mq },
                    nyBeregningContext = { testContext },
                )

            consumer.use { mq.deliver(TextMessageFake(gyldigXml)) }

            (behandledeOppdrag.single() is Innsending.Utbetaling) shouldBe true
            mq.events shouldBe listOf(TransactionalTestMQ.Event.CommitAttempt)
        }

        listOf(
            "feilformatert XML" to "<oppdrag>",
            "ugyldig oppdrag" to gyldigXml.replace("<sats>924</sats>", "<sats>ugyldig</sats>"),
            "simulering" to simuleringXml,
        ).forEach { (beskrivelse, xml) ->
            test("sender $beskrivelse til BOQ") {
                val mq = FakeMQ()
                val consumer =
                    OppdragXmlConsumer(
                        config = testConfig,
                        oppdragslagrer = { feilendeBevisLagrer },
                        mqFactory = { mq },
                        nyBeregningContext = { testContext },
                    )

                consumer.use { mq.motta(xml) }

                mq.sendteMeldinger() shouldBe listOf(OPPDRAG_BOQ to xml)
            }
        }

        test("sender meldingen til BOQ når en lytter feiler") {
            val mq = FakeMQ()
            val consumer =
                OppdragXmlConsumer(
                    config = testConfig,
                    oppdragslagrer = { feilendeBevisLagrer },
                    oppdragslyttere = listOf(InternOppdragslytter { _, _, _ -> error("Lytteren feilet") }),
                    mqFactory = { mq },
                    nyBeregningContext = { testContext },
                )

            consumer.use { mq.motta(gyldigXml) }

            mq.sendteMeldinger() shouldBe listOf(OPPDRAG_BOQ to gyldigXml)
        }

        test("sender meldingen til BOQ før mottaket bekreftes") {
            val ugyldigXml = "<oppdrag>"
            val mq = TransactionalTestMQ()
            val consumer =
                OppdragXmlConsumer(
                    config = testConfig,
                    oppdragslagrer = { feilendeBevisLagrer },
                    mqFactory = { mq },
                    nyBeregningContext = { testContext },
                )

            consumer.use { mq.deliver(TextMessageFake(ugyldigXml)) }

            mq.events shouldBe
                listOf(
                    TransactionalTestMQ.Event.SendAttempt(OPPDRAG_BOQ, ugyldigXml),
                    TransactionalTestMQ.Event.CommitAttempt,
                )
        }

        test("ruller tilbake mottaket og varsler ingen lyttere når oppdragslagring feiler") {
            val feil = IllegalStateException("Lagring av oppdrag feilet")
            var varslet = false
            val mq = TransactionalTestMQ()
            val lagrer =
                object : Oppdragslagrer {
                    override fun lagreBevis(bevis: Bevis): Long = 1L

                    override fun lagreOppdrag(
                        bevisId: Long,
                        oppdrag: Innsending,
                    ): Unit = throw feil
                }
            val consumer =
                OppdragXmlConsumer(
                    config = testConfig,
                    oppdragslagrer = { lagrer },
                    oppdragslyttere = listOf(InternOppdragslytter { _, _, _ -> varslet = true }),
                    mqFactory = { mq },
                    nyBeregningContext = { testContext },
                )

            consumer.use {
                shouldThrow<IllegalStateException> { mq.deliver(TextMessageFake(gyldigXml)) } shouldBe feil
            }

            varslet shouldBe false
            mq.events shouldBe listOf(TransactionalTestMQ.Event.Rollback)
        }

        test("ruller tilbake mottaket når sending til BOQ feiler") {
            val feil = IllegalStateException("Feilkøen er utilgjengelig")
            val mq = TransactionalTestMQ().apply { sendFailure = feil }
            val consumer =
                OppdragXmlConsumer(
                    config = testConfig,
                    oppdragslagrer = { feilendeBevisLagrer },
                    mqFactory = { mq },
                    nyBeregningContext = { testContext },
                )

            consumer.use {
                shouldThrow<IllegalStateException> { mq.deliver(TextMessageFake("<oppdrag>")) } shouldBe feil
            }

            mq.events shouldBe
                listOf(
                    TransactionalTestMQ.Event.SendAttempt(OPPDRAG_BOQ, "<oppdrag>"),
                    TransactionalTestMQ.Event.Rollback,
                )
        }
    })

internal val feilendeBevisLagrer =
    object : Oppdragslagrer {
        override fun lagreBevis(bevis: Bevis) = throw IllegalStateException("Lagring av bevis feilet")

        override fun lagreOppdrag(
            bevisId: Long,
            oppdrag: Innsending,
        ) = throw IllegalStateException("Lagring av oppdrag feilet")
    }

private const val OPPDRAG_BOQ = "OPPDRAG_BOQ"

private val testConfig =
    mapOf(
        "OPPDRAGSMOTTAK_MQ_HOST" to "localhost",
        "OPPDRAGSMOTTAK_MQ_PORT" to "1414",
        "OPPDRAGSMOTTAK_MQ_CHANNEL" to "TEST",
        "OPPDRAGSMOTTAK_MQ_MANAGER" to "TEST",
        "OPPDRAGSMOTTAK_MQ_USERNAME" to "test",
        "OPPDRAGSMOTTAK_MQ_PASSWORD" to "test",
        "OPPDRAGSMOTTAK_MQ_QUEUE" to "OPPDRAG",
    )

private fun FakeMQ.motta(xml: String) {
    context.consumers.values
        .single()
        .messageListener
        .onMessage(TextMessageFake(xml))
}

private fun FakeMQ.sendteMeldinger(): List<Pair<String, String>> =
    context.sent.flatMap { (destination, messages) ->
        messages.map { (destination as MQQueue).baseQueueName to (it as TextMessage).text }
    }

val testContext =
    object : BeregningContext {
        override val outbox = Outbox()
        override val handle: Handle? = null

        override fun <R> invoke(block: BeregningContext.() -> R): R = block()
    }
