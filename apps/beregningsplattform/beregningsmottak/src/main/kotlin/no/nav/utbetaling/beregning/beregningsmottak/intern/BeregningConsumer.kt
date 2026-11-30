package no.nav.utbetaling.beregning.beregningsmottak.intern

import com.ibm.mq.jakarta.jms.MQQueue
import jakarta.jms.TextMessage

import no.nav.utbetaling.beregning.beregningsmottak.Beregningslytter
import no.nav.utbetaling.beregning.beregningsmottak.Stormaskinberegning
import no.nav.utbetaling.beregning.log.Log
import no.nav.utbetaling.beregning.mq.DefaultMQ
import no.nav.utbetaling.beregning.mq.DefaultMQConsumer
import no.nav.utbetaling.beregning.mq.DefaultMQProducer
import no.nav.utbetaling.beregning.mq.MQConfig

internal class BeregningConsumer(
    config: Map<String, String>,
    private val beregningslyttere: List<Beregningslytter> = emptyList(),
) : AutoCloseable {
    private val mq =
        DefaultMQ(
            MQConfig(
                host = config.hentConfig("beregningsmottakMq.host"),
                port = config.hentConfig("beregningsmottakMq.port").toInt(),
                channel = config.hentConfig("beregningsmottakMq.channel"),
                manager = config.hentConfig("beregningsmottakMq.manager"),
                username = config.hentConfig("beregningsmottakMq.username"),
                password = config.hentConfig("beregningsmottakMq.password"),
            ),
        )
    private val queuenavn = config.hentConfig("beregningsmottakMq.queue")
    private val consumer = DefaultMQConsumer(mq, MQQueue(queuenavn), ::onMessage)
    private val errorProducer = DefaultMQProducer(mq, MQQueue("${queuenavn}_BOQ"))

    fun start() {
        Log.info("Starter ikke beregningsmottak sin MQ-consumer ennå")
        // consumer.start()
    }

    override fun close() {
        // consumer.close()
    }

    private fun onMessage(message: TextMessage) {
        // TODO mappe message til en Stormaskinberegning
        val stormaskinberegning = Stormaskinberegning(todo = "TODO")
        beregningslyttere.forEach { it.nyBeregning(stormaskinberegning) }
    }
}

private fun Map<String, String>.hentConfig(key: String): String = requireNotNull(this[key]) { "Mangler config for $key" }
