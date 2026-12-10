package no.nav.utbetaling.beregning.oppdragsmottak.intern

import java.time.Instant

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking

import com.ibm.mq.jakarta.jms.MQQueue
import jakarta.jms.TextMessage
import libs.log.Log
import libs.log.secureLog
import libs.mq.DefaultMQ
import libs.mq.DefaultMQConsumer
import libs.mq.DefaultMQProducer
import libs.mq.MQ
import libs.mq.MQConfig
import libs.oppdrag.Oppdrag

internal class OppdragXmlConsumer(
    config: Map<String, String>,
    private val oppdragslyttere: List<InternOppdragslytter> = emptyList(),
    mqFactory: (MQConfig) -> MQ = ::DefaultMQ,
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
    private val consumer = DefaultMQConsumer(mq, MQQueue(queueName), ::onMessage)
    private val errorProducer = DefaultMQProducer(mq, MQQueue("${queueName}_BOQ"))

    fun start() {
        consumer.start()
        Log.info("Oppdragsmottak startet og lytter på kø: $queueName")
    }

    override fun close() {
        consumer.close()
        Log.info("Oppdragsmottak avsluttet lytting på kø: $queueName")
    }

    private fun onMessage(message: TextMessage) =
        runBlocking<Unit> {
            val xml = message.text

            runCatching {
                val innsending =
                    Innsending(
                        xml = xml,
                        id = message.jmsMessageID,
                        tidspunkt = Instant.ofEpochMilli(message.jmsTimestamp),
                    )
                val oppdrag = Oppdrag.fraXml(innsending.xml)
                oppdragslyttere.forEach { it.nyttOppdrag(innsending, oppdrag) }
                when (oppdrag) {
                    is Oppdrag.UgyldigOppdrag -> throw oppdrag.feil
                    is Oppdrag.UgyldigKombinasjon -> throw oppdrag.feil
                    is Oppdrag.Simulering -> error("Kan ikke motta simulering via MQ")
                    is Oppdrag.Utbetaling -> Unit
                }
            }.onFailure {
                if (it is CancellationException) throw it
                Log.error("Oppdragsmottak feilet. Sender meldingen til BOQ")
                errorProducer.produce(xml)
                secureLog.error(
                    "Oppdrag sendt til BOQ. Meldings-ID: {}, feiltype: {}, feilmelding: {}, XML: {}",
                    message.jmsMessageID,
                    it.javaClass.name,
                    it.message,
                    xml,
                )
            }
        }
}
