package no.nav.utbetaling.beregning.oppdragsmottak.intern

import com.ibm.mq.jakarta.jms.MQQueue
import jakarta.jms.TextMessage

import no.nav.utbetaling.beregning.log.Log
import no.nav.utbetaling.beregning.log.secureLog
import no.nav.utbetaling.beregning.mq.DefaultMQ
import no.nav.utbetaling.beregning.mq.DefaultMQConsumer
import no.nav.utbetaling.beregning.mq.DefaultMQProducer
import no.nav.utbetaling.beregning.mq.MQConfig
import no.nav.utbetaling.beregning.oppdrag.Oppdrag
import no.nav.utbetaling.beregning.oppdragsmottak.Oppdragslytter

internal class OppdragXmlConsumer(
    config: Map<String, String>,
    private val oppdragslyttere: List<Oppdragslytter> = emptyList(),
) : AutoCloseable {
    private val mq =
        DefaultMQ(
            MQConfig(
                host = config.hentConfig("oppdragsmottakMq.host"),
                port = config.hentConfig("oppdragsmottakMq.port").toInt(),
                channel = config.hentConfig("oppdragsmottakMq.channel"),
                manager = config.hentConfig("oppdragsmottakMq.manager"),
                username = config.hentConfig("oppdragsmottakMq.username"),
                password = config.hentConfig("oppdragsmottakMq.password"),
            ),
        )
    private val queueName = config.hentConfig("oppdragsmottakMq.queue")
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

    private fun onMessage(message: TextMessage) {
        val oppdrag = Oppdrag.fraXml(message.text)
        oppdragslyttere.forEach { it.nyttOppdrag(oppdrag) }
        // TODO: Lagre i database
        secureLog.info("Received MQ message: {}", oppdrag.toString())
    }
}

private fun Map<String, String>.hentConfig(key: String): String = requireNotNull(this[key]) { "Mangler config for $key" }
