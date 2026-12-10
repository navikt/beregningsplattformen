package no.nav.utbetaling.beregning.beregningsmottak.intern

import java.time.Instant

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking

import com.ibm.mq.jakarta.jms.MQQueue
import jakarta.jms.TextMessage
import libs.kotlinx.KotlinxJson
import libs.log.Log
import libs.mq.DefaultMQ
import libs.mq.DefaultMQConsumer
import libs.mq.DefaultMQProducer
import libs.mq.MQConfig

import no.nav.utbetaling.beregning.beregningsmottak.Beregningslytter
import no.nav.utbetaling.beregning.beregningsmottak.LockResponse
import no.nav.utbetaling.beregning.beregningsmottak.LockStatusCode
import no.nav.utbetaling.beregning.beregningsmottak.StormaskinberegningsMelding

internal class BeregningConsumer(
    config: Map<String, String> = System.getenv(),
    private val beregningslyttere: List<Beregningslytter> = emptyList(),
    private val persisteringsLytter: PersisteringsLytter,
) : AutoCloseable {
    private fun Map<String, String>.configFor(key: String): String = requireNotNull(this[key]) { "Mangler config for $key" }

    private val mqConfig =
        MQConfig(
            host = config.configFor("BEREGNINGSMOTTAK_MQ_HOST"),
            port = config.configFor("BEREGNINGSMOTTAK_MQ_PORT").toInt(),
            channel = config.configFor("BEREGNINGSMOTTAK_MQ_CHANNEL"),
            manager = config.configFor("BEREGNINGSMOTTAK_MQ_MANAGER"),
            username = config.configFor("BEREGNINGSMOTTAK_MQ_USERNAME"),
            password = config.configFor("BEREGNINGSMOTTAK_MQ_PASSWORD"),
        )

    private val mq = DefaultMQ(mqConfig)
    private val queuenavn = config.configFor("BEREGNINGSMOTTAK_MQ_QUEUE")
    private val consumer = DefaultMQConsumer(mq, MQQueue(queuenavn), ::onMessage)
    private val errorProducer = DefaultMQProducer(mq, MQQueue("${queuenavn}_BOQ"))
    private val lockProducer = StormaskinLockProducer(mq)

    fun start() {
        Log.info("Starter ikke beregningsmottak sin MQ-consumer ennå")
        consumer.start()
    }

    override fun close() {
        consumer.close()
    }

    private fun onMessage(message: TextMessage): Unit =
        runBlocking {
            // TODO: Bevistabell?
            val jmsMessage = message.text

            runCatching {
                val stormaskinberegningMelding = KotlinxJson.decodeFromString<StormaskinberegningsMelding>(jmsMessage)
                when {
                    stormaskinberegningMelding.lockRequest != null ->
                        lockProducer.sendLockStatus(
                            message.jmsReplyTo ?: error("Mangler reply-kø."),
                            message.jmsMessageID,
                            KotlinxJson.encodeToString(
                                LockResponse(
                                    lockId = 1234567890L, // TODO: Hardkodet fordi vi ikke har noen DB for låser ennå
                                    status = LockStatusCode.OK,
                                ),
                            ),
                        )

                    stormaskinberegningMelding.unlockId != null ->
                        lockProducer.sendLockStatus(
                            message.jmsReplyTo ?: error("Mangler reply-kø."),
                            message.jmsMessageID,
                            KotlinxJson.encodeToString(
                                LockResponse(
                                    lockId = stormaskinberegningMelding.unlockId,
                                    status = LockStatusCode.OK,
                                ),
                            ),
                        )
                }
                stormaskinberegningMelding
            }.onFailure {
                if (it is CancellationException) throw it
                Log.error("Beregningsmottak feilet ${it.message}")
                persisteringsLytter.nyStormaskinberegningsmeldingFeil(message.text, it.message ?: "Ukjent feil", message.jmsMessageID, Instant.ofEpochMilli(message.jmsTimestamp))
            }.onSuccess {
                Log.info("Beregningsdata motatt")
                persisteringsLytter.nyStormaskinberegningsmelding(message.text, it.beregninger ?: emptyList(), message.jmsMessageID, Instant.ofEpochMilli(message.jmsTimestamp))
                it.beregninger?.forEach { beregningsdata ->
                    beregningslyttere.forEach {
                        it.nyBeregning(beregningsdata)
                    }
                }
            }
        }
}
