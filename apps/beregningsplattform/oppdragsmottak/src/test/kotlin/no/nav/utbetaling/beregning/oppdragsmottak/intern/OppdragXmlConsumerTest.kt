package no.nav.utbetaling.beregning.oppdragsmottak.intern

import com.ibm.mq.jakarta.jms.MQQueue
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import jakarta.jms.JMSContext
import jakarta.jms.TextMessage
import libs.mq.FakeMQ
import libs.mq.MQ
import libs.mq.TextMessageFake
import libs.oppdrag.Oppdrag

class OppdragXmlConsumerTest :
    FunSpec({
        val gyldigXml = requireNotNull(javaClass.getResource("/NyttOppdragDP.xml")).readText()
        val simuleringXml = gyldigXml.replace("<kodeAksjon>1</kodeAksjon>", "<kodeAksjon>3</kodeAksjon>")

        test("behandler gyldig XML uten å sende til BOQ") {
            val mq = FakeMQ()
            var behandlet: Oppdrag? = null
            val consumer =
                OppdragXmlConsumer(
                    testConfig,
                    listOf(InternOppdragslytter { _, oppdrag -> behandlet = oppdrag }),
                    mqFactory = { mq },
                )

            consumer.use { mq.motta(gyldigXml) }

            (behandlet is Oppdrag.Utbetaling) shouldBe true
            mq.sendteMeldinger() shouldBe emptyList()
        }

        listOf(
            "feilformatert XML" to "<oppdrag>",
            "ugyldig oppdrag" to gyldigXml.replace("<sats>924</sats>", "<sats>ugyldig</sats>"),
            "simulering" to simuleringXml,
        ).forEach { (beskrivelse, xml) ->
            test("sender $beskrivelse til BOQ") {
                val mq = FakeMQ()
                val consumer = OppdragXmlConsumer(testConfig, mqFactory = { mq })

                consumer.use { mq.motta(xml) }

                mq.sendteMeldinger() shouldBe listOf("OPPDRAG_BOQ" to xml)
            }
        }

        test("registrerer feltmetrikker for både behandlede oppdrag og oppdrag sendt til BOQ") {
            val mq = FakeMQ()
            val registry = SimpleMeterRegistry()
            val consumer =
                OppdragXmlConsumer(
                    testConfig,
                    listOf(MetricsLytter(registry)),
                    mqFactory = { mq },
                )

            consumer.use {
                mq.motta(gyldigXml)
                mq.motta(simuleringXml)
            }

            registry
                .find("innsendte_felt")
                .tag("oppdragstype", "utbetaling")
                .counters()
                .isNotEmpty() shouldBe true
            registry
                .find("innsendte_felt")
                .tag("oppdragstype", "simulering")
                .counters()
                .isNotEmpty() shouldBe true
        }

        test("sender meldingen til BOQ når en lytter feiler") {
            val mq = FakeMQ()
            val consumer =
                OppdragXmlConsumer(
                    testConfig,
                    listOf(InternOppdragslytter { _, _ -> error("Lytteren feilet") }),
                    mqFactory = { mq },
                )

            consumer.use { mq.motta(gyldigXml) }

            mq.sendteMeldinger() shouldBe listOf("OPPDRAG_BOQ" to gyldigXml)
        }

        test("kaster feilen videre når meldingen ikke kan sendes til BOQ") {
            val feil = IllegalStateException("BOQ er utilgjengelig")
            val mq = FakeMQ()
            val mqMedFeil =
                object : MQ by mq {
                    override fun <T : Any> transaction(block: (JMSContext) -> T): T = throw feil
                }
            val consumer = OppdragXmlConsumer(testConfig, mqFactory = { mqMedFeil })

            consumer.use {
                shouldThrow<IllegalStateException> { mq.motta("<oppdrag>") } shouldBe feil
            }

            mq.sendteMeldinger() shouldBe emptyList()
        }
    })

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
