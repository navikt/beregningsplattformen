package no.nav.utbetaling.beregning.oppdragsmottak.intern

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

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

import no.nav.utbetaling.beregning.oppdragsmottak.Oppdragslytter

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

        test("kaster kansellering videre uten å sende til BOQ eller varsle neste lytter") {
            val feil = CancellationException("Behandlingen ble kansellert")
            val mq = FakeMQ()
            var nesteLytterKalt = false
            var bekreftet = false
            val mqMedKvittering =
                object : MQ by mq {
                    override fun <T : Any> transacted(
                        ctx: JMSContext,
                        block: () -> T,
                    ): T = block().also { bekreftet = true }
                }
            val consumer =
                OppdragXmlConsumer(
                    testConfig,
                    listOf(
                        InternOppdragslytter { _, _ ->
                            delay(1)
                            throw feil
                        },
                        InternOppdragslytter { _, _ -> nesteLytterKalt = true },
                    ),
                    mqFactory = { mqMedKvittering },
                )

            consumer.use {
                shouldThrow<CancellationException> { mq.motta(gyldigXml) } shouldBe feil
            }

            nesteLytterKalt shouldBe false
            bekreftet shouldBe false
            mq.sendteMeldinger() shouldBe emptyList()
        }

        test("venter på suspenderende offentlige lyttere i opprinnelig rekkefølge") {
            val mq = FakeMQ()
            val hendelser = mutableListOf<String>()
            val mqMedKvittering =
                object : MQ by mq {
                    override fun <T : Any> transacted(
                        ctx: JMSContext,
                        block: () -> T,
                    ): T = block().also { hendelser.add("bekreftet") }
                }
            val lytter =
                object : Oppdragslytter {
                    override suspend fun nyttOppdrag(oppdrag: Oppdrag) {
                        hendelser.add("før suspensjon")
                        delay(1)
                        hendelser.add("etter suspensjon")
                    }
                }
            val consumer =
                OppdragXmlConsumer(
                    testConfig,
                    listOf(
                        lytter.somIntern(),
                        InternOppdragslytter { _, _ -> hendelser.add("neste lytter") },
                    ),
                    mqFactory = { mqMedKvittering },
                )

            consumer.use { mq.motta(gyldigXml) }

            hendelser shouldBe listOf("før suspensjon", "etter suspensjon", "neste lytter", "bekreftet")
            mq.sendteMeldinger() shouldBe emptyList()
        }

        test("sender til BOQ ved feil etter suspensjon uten å varsle neste lytter") {
            val mq = FakeMQ()
            var nesteLytterKalt = false
            val consumer =
                OppdragXmlConsumer(
                    testConfig,
                    listOf(
                        InternOppdragslytter { _, _ ->
                            delay(1)
                            error("Lytteren feilet etter suspensjon")
                        },
                        InternOppdragslytter { _, _ -> nesteLytterKalt = true },
                    ),
                    mqFactory = { mq },
                )

            consumer.use { mq.motta(gyldigXml) }

            nesteLytterKalt shouldBe false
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

internal val testConfig =
    mapOf(
        "OPPDRAGSMOTTAK_MQ_HOST" to "localhost",
        "OPPDRAGSMOTTAK_MQ_PORT" to "1414",
        "OPPDRAGSMOTTAK_MQ_CHANNEL" to "TEST",
        "OPPDRAGSMOTTAK_MQ_MANAGER" to "TEST",
        "OPPDRAGSMOTTAK_MQ_USERNAME" to "test",
        "OPPDRAGSMOTTAK_MQ_PASSWORD" to "test",
        "OPPDRAGSMOTTAK_MQ_QUEUE" to "OPPDRAG",
    )

internal fun FakeMQ.motta(xml: String) {
    context.consumers.values
        .single()
        .messageListener
        .onMessage(TextMessageFake(xml))
}

internal fun FakeMQ.sendteMeldinger(): List<Pair<String, String>> =
    context.sent.flatMap { (destination, messages) ->
        messages.map { (destination as MQQueue).baseQueueName to (it as TextMessage).text }
    }
