package no.nav.utbetaling.beregning.oppdragsmottak

import com.ibm.mq.jakarta.jms.MQQueue
import jakarta.jms.TextMessage

import no.nav.utbetaling.beregning.log.Log
import no.nav.utbetaling.beregning.log.secureLog
import no.nav.utbetaling.beregning.mq.DefaultMQ
import no.nav.utbetaling.beregning.mq.DefaultMQConsumer
import no.nav.utbetaling.beregning.mq.MQConfig
import no.nav.utbetaling.beregning.oppdrag.Oppdrag

internal class OppdragXmlConsumer(
    config: MQConfig,
    private val oppdragslyttere: List<Oppdragslytter> = emptyList(),
) : AutoCloseable {
    private val queueName = config.queueName
    private val consumer = DefaultMQConsumer(DefaultMQ(config), MQQueue(queueName), ::onMessage)

    fun start() {
        consumer.start()
        Log.info("Oppdragsmottak startet og lytter på kø: $queueName")
    }

    override fun close() {
        consumer.close()
        Log.info("Oppdragsmottak avsluttet lytting på kø: $queueName")
    }

    private fun onMessage(message: TextMessage) {
        val oppdrag = Oppdrag.fraXml(message.text)
        oppdragslyttere.forEach { it.nyttOppdrag(oppdrag) }
        // TODO: Lagre i database
        secureLog.info("Received MQ message: {}", oppdrag.toString())
    }
}
