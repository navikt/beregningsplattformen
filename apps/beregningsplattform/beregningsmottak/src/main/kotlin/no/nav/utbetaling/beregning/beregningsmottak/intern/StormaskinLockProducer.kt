package no.nav.utbetaling.beregning.beregningsmottak.intern

import com.ibm.mq.jakarta.jms.MQQueue
import com.ibm.msg.client.jakarta.wmq.WMQConstants
import jakarta.jms.DeliveryMode
import jakarta.jms.Destination

import no.nav.utbetaling.beregning.mq.MQ

class StormaskinLockProducer(
    private val mq: MQ,
) {
    fun sendLockStatus(
        replyDestination: Destination,
        correlationId: String,
        response: String,
    ) {
        if (replyDestination is MQQueue) {
            replyDestination.targetClient = WMQConstants.WMQ_CLIENT_NONJMS_MQ
        }

        mq.transaction { context ->
            val message =
                context.createTextMessage(response).apply {
                    jmsCorrelationID = correlationId
                }

            context
                .createProducer()
                .setDeliveryMode(DeliveryMode.NON_PERSISTENT)
                .send(replyDestination, message)
        }
    }
}
