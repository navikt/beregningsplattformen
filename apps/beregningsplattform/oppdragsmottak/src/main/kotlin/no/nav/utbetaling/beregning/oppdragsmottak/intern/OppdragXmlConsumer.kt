package no.nav.utbetaling.beregning.oppdragsmottak.intern

import java.time.Instant

import com.ibm.mq.jakarta.jms.MQQueue
import jakarta.jms.TextMessage
import libs.log.Log
import libs.mq.DefaultMQ
import libs.mq.DefaultMQConsumer
import libs.mq.MQConfig
import libs.oppdrag.Oppdrag

internal class OppdragXmlConsumer(
    config: Map<String, String>,
    private val oppdragslyttere: List<InternOppdragslytter> = emptyList(),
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

    private val queueName = config.configFor("OPPDRAGSMOTTAK_MQ_QUEUE")
    private val consumer = DefaultMQConsumer(DefaultMQ(mqConfig), MQQueue(queueName), ::onMessage)

    fun start() {
        consumer.start()
        Log.info("Oppdragsmottak startet og lytter på kø: $queueName")
    }

    override fun close() {
        consumer.close()
        Log.info("Oppdragsmottak avsluttet lytting på kø: $queueName")
    }

    private fun onMessage(message: TextMessage) {
        val innsending =
            Innsending(
                xml = message.text,
                id = message.jmsMessageID,
                tidspunkt = Instant.ofEpochMilli(message.jmsTimestamp),
            )
        val oppdrag = Oppdrag.fraXml(innsending.xml)
        oppdragslyttere.forEach { it.nyttOppdrag(innsending, oppdrag) }
    }
}
