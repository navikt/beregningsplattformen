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
    config: MQConfig,
    private val beregningslyttere: List<Beregningslytter> = emptyList(),
) : AutoCloseable {
    private val mq = DefaultMQ(config)
    private val queuenavn = config.queueName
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
