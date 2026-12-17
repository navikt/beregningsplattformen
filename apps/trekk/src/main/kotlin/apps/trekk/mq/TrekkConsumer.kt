package apps.trekk.mq

import apps.trekk.Metrics
import apps.trekk.TrekkService
import com.ibm.mq.jakarta.jms.MQQueue
import jakarta.jms.TextMessage
import libs.log.open
import libs.log.sensitive
import libs.mq.DefaultMQConsumer
import libs.mq.MQ

class TrekkConsumer(
    private val trekkService: TrekkService,
    mq: MQ,
    listenerQueue: MQQueue,
) : AutoCloseable {
    private val consumer = DefaultMQConsumer(mq, listenerQueue, open, ::onMessage)

    fun start() = consumer.start()

    override fun close() = consumer.close()

    private fun onMessage(message: TextMessage) {
        val meldingsId = checkNotNull(message.jmsMessageID) { "JMS-meldingen mangler meldings-ID" }
        val trekkJson = checkNotNull(message.getBody(String::class.java)) {"Kunne ikke lese trekkmeldingen fra MQ"}

        try {
            sensitive.info("Mottatt trekkvedtak fra OppdragZ: $trekkJson")
            trekkService.lagreTrekkvedtakBevisOgJobb(trekkJson, meldingsId)
            Metrics.trekkOkCounter.inc()
        } catch (exception: Exception) {
            open.error("Lagring av trekkmeldingen $meldingsId feilet", exception)
            sensitive.error("Mottatt trekkvedtak fra OppdragZ feilet: $trekkJson")
            Metrics.trekkFeiletCounter.inc()
            throw exception

        }
        Metrics.trekkOkCounter.inc()
    }
}
