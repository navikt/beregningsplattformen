package apps.beregningsplattform.oppdragsmottak.intern

import java.time.Instant

import com.ibm.mq.jakarta.jms.MQQueue
import jakarta.jms.JMSContext
import jakarta.jms.TextMessage
import libs.beregningcontext.BeregningContext
import libs.log.open
import libs.log.openLogger
import libs.log.sensitive
import libs.mq.DefaultMQ
import libs.mq.DefaultMQConsumer
import libs.mq.DefaultMQProducer
import libs.mq.MQ
import libs.mq.MQConfig
import libs.oppdrag.Innsending

internal class OppdragXmlConsumer(
    config: Map<String, String>,
    private val oppdragslyttere: List<InternOppdragslytter> = emptyList(),
    mqFactory: (MQConfig) -> MQ = { DefaultMQ(it, openLogger(OppdragXmlConsumer::class)) },
    val nyBeregningContext: () -> BeregningContext,
    val oppdragslagrer: (BeregningContext) -> Oppdragslagrer = { EkteOppdragslagrer(it) },
) : AutoCloseable {
    private val mqConfig =
        MQConfig(
            host = config.configFor("OPPDRAGSMOTTAK_MQ_HOST"),
            port = config.configFor("OPPDRAGSMOTTAK_MQ_PORT").toInt(),
            channel = config.configFor("OPPDRAGSMOTTAK_MQ_CHANNEL"),
            manager = config.configFor("OPPDRAGSMOTTAK_MQ_MANAGER"),
            username = config.configFor("OPPDRAGSMOTTAK_MQ_USERNAME"),
            password = config.configFor("OPPDRAGSMOTTAK_MQ_PASSWORD"),
        )

    private val mq = mqFactory(mqConfig)
    private val queueName = config.configFor("OPPDRAGSMOTTAK_MQ_QUEUE")
    private val consumer = DefaultMQConsumer(mq, MQQueue(queueName), open, ::onMessage)
    private val errorProducer = DefaultMQProducer(mq, MQQueue("${queueName}_BOQ"), open)

    fun start() {
        consumer.start()
        open.info("Oppdragsmottak startet og lytter på kø: $queueName")
    }

    override fun close() {
        consumer.close()
        open.info("Oppdragsmottak avsluttet lytting på kø: $queueName")
    }

    private fun onMessage(
        message: TextMessage,
        context: JMSContext,
    ) {
        val beregningContext = nyBeregningContext()

        val bevis =
            Bevis(
                xml = message.text,
                id = message.jmsMessageID,
                tidspunkt = Instant.ofEpochMilli(message.jmsTimestamp),
            )

        val bevisresultat =
            beregningContext {
                runCatching {
                    oppdragslagrer(this).lagreBevis(bevis)
                }
            }

        bevisresultat
            .onSuccess { bevisId ->
                val innsending = Innsending.fraXml(bevis.xml)
                beregningContext {
                    runCatching {
                        oppdragslagrer(this).lagreOppdrag(bevisId, innsending)
                    }.onSuccess {
                        oppdragslyttere.forEach { it.nyttOppdrag(this, bevis, innsending) }
                    }.onFailure { feil ->
                        open.error("Fikk lagret bevis, men feilet på lagring av oppdrag")
                        sensitive.error("Fikk lagret bevis, men feilet på lagring av oppdrag. Meldings-ID: {}", message.jmsMessageID, feil)
                        throw feil
                    }
                }
            }.onFailure { feil ->
                open.error("Lagring av oppdragsbevis feilet. Sender meldingen til BOQ")
                errorProducer.produce(bevis.xml, context)
                sensitive.error(
                    "Videresending til feilkøen avventer MQ-commit. Meldings-ID: {}, XML: {}",
                    message.jmsMessageID,
                    bevis.xml,
                    feil,
                )
            }
    }
}
