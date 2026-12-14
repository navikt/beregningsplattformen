package libs.mq

import com.ibm.mq.jakarta.jms.MQQueue
import jakarta.jms.Destination
import jakarta.jms.JMSConsumer
import jakarta.jms.JMSContext
import jakarta.jms.JMSProducer
import jakarta.jms.Message
import jakarta.jms.TextMessage
import org.slf4j.helpers.NOPLogger

class TransactionalTestMQ(
    private val observer: EventObserver? = null,
) : MQ {
    private val recordedEvents = mutableListOf<Event>()
    val events: List<Event> get() = recordedEvents.toList()
    var sendFailure: RuntimeException? = null
    var commitFailure: RuntimeException? = null

    private val defaultMQ = DefaultMQ(MQConfig("localhost", 1414, "TEST", "TEST", "test", "test"), NOPLogger.NOP_LOGGER)
    private val consumer = JMSConsumerFake()
    private val receiveContext: JMSContext = TestContext()
    private var contextRequested = false

    override val context: JMSContext
        get() {
            check(!contextRequested) {
                "Reuse the receive context instead of requesting a new JMS context"
            }
            contextRequested = true
            return receiveContext
        }

    fun deliver(message: TextMessage) {
        consumer.messageListener.onMessage(message)
    }

    override fun depth(queue: MQQueue): Int = error("Queue depth is not supported by this fixture")

    override fun <T : Any> transaction(block: (JMSContext) -> T): T = error("Expected the receive transaction, not a separate transaction")

    override fun <T : Any> transacted(
        ctx: JMSContext,
        block: () -> T,
    ): T = defaultMQ.transacted(ctx, block)

    private fun record(event: Event) {
        recordedEvents.add(event)
        observer?.onEvent(event)
    }

    fun interface EventObserver {
        fun onEvent(event: Event)
    }

    sealed class Event {
        data class SendAttempt(
            val destination: String,
            val text: String,
        ) : Event()

        object CommitAttempt : Event()

        object Rollback : Event()
    }

    private inner class TestContext : JMSContext by JMSContextFake() {
        override fun createConsumer(dest: Destination): JMSConsumer = consumer

        override fun createProducer(): JMSProducer = TestProducer()

        override fun commit() {
            record(Event.CommitAttempt)
            commitFailure?.let { throw it }
        }

        override fun rollback() {
            record(Event.Rollback)
        }
    }

    private inner class TestProducer : JMSProducerStub() {
        override fun send(
            dest: Destination,
            message: Message,
        ): JMSProducer {
            val queue = dest as MQQueue
            val text = (message as TextMessage).text
            record(Event.SendAttempt(queue.baseQueueName, text))
            sendFailure?.let { throw it }
            return this
        }

        override fun setJMSReplyTo(dest: Destination): JMSProducer = this
    }
}
