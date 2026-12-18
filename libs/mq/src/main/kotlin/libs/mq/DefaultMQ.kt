package libs.mq

import java.util.UUID

import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

import com.ibm.mq.constants.CMQC
import com.ibm.mq.jakarta.jms.MQConnectionFactory
import com.ibm.mq.jakarta.jms.MQQueue
import com.ibm.msg.client.jakarta.jms.JmsConstants
import com.ibm.msg.client.jakarta.wmq.WMQConstants
import io.opentelemetry.api.trace.SpanBuilder
import io.opentelemetry.api.trace.SpanKind
import io.opentelemetry.api.trace.StatusCode
import jakarta.jms.ExceptionListener
import jakarta.jms.JMSConsumer
import jakarta.jms.JMSContext
import jakarta.jms.JMSException
import jakarta.jms.JMSProducer
import jakarta.jms.Message
import jakarta.jms.MessageListener
import jakarta.jms.TextMessage
import org.slf4j.Logger

interface MQProducer {
    fun produce(
        message: String,
        config: JMSProducer.() -> Unit = {},
    ): String
}

class DefaultMQProducer(
    private val mq: MQ,
    private val queue: MQQueue,
    private val logger: Logger,
) : MQProducer {
    override fun produce(
        message: String,
        config: JMSProducer.() -> Unit,
    ): String {
        logger.info("Producing message on ${queue.baseQueueName}")
        return mq.transaction { ctx ->
            ctx.clientID = UUID.randomUUID().toString()
            produce(message, ctx, config)
        }
    }

    fun produce(
        message: String,
        context: JMSContext,
        config: JMSProducer.() -> Unit = {},
    ): String {
        val producer = context.createProducer().apply(config)
        val textMessage = context.createTextMessage(message)
        Tracing.startSpan(
            "mq.produce",
            { builder ->
                builder
                    .setSpanKind(SpanKind.PRODUCER)
                    .setAttribute("messaging.system", "ibmmq")
                    .setAttribute("messaging.destination", queue.baseQueueName)
                    .setAttribute("messaging.operation", "send")
            },
        ) { span ->
            Tracing.inject(textMessage)
            producer.send(queue, textMessage)
            span.setAttribute("messaging.message_id", textMessage.jmsMessageID)
        }
        return textMessage.jmsMessageID
    }
}

interface MQConsumer :
    AutoCloseable,
    ExceptionListener {
    fun start()
}

open class DefaultMQConsumer(
    private val mq: MQ,
    private val queue: MQQueue,
    private val logger: Logger,
    private val onMessage: (TextMessage, JMSContext) -> Unit,
) : MQConsumer {
    constructor(
        mq: MQ,
        queue: MQQueue,
        logger: Logger,
        onMessage: (TextMessage) -> Unit,
    ) : this(mq, queue, logger, { message, _ -> onMessage(message) })

    private var context = createContext()
    private var consumer = createConsumer()

    private fun createContext(): JMSContext =
        mq.context.apply {
            autoStart = false
            exceptionListener = this@DefaultMQConsumer
        }

    private fun createConsumer(): JMSConsumer =
        context.createConsumer(queue).apply {
            messageListener = MessageListener(::consume)
        }

    private fun consume(message: Message) {
        logger.info("Consuming message on ${queue.baseQueueName}")
        val receivingContext = context
        mq.transacted(receivingContext) {
            require(message is TextMessage) {
                "Expected TextMessage on ${queue.baseQueueName}, received ${message.javaClass.name}"
            }
            Tracing.startSpan(
                queue.baseQueueName,
                { builder -> receiveSpan(builder, message) },
            ) { span ->
                try {
                    span.addEvent("message received")
                    onMessage(message, receivingContext)
                    span.addEvent("message processed")
                } catch (e: Exception) {
                    span.recordException(e)
                    span.setStatus(StatusCode.ERROR)
                    throw e
                }
            }
        }
    }

    private fun receiveSpan(
        builder: SpanBuilder,
        message: TextMessage,
    ): SpanBuilder =
        builder
            .setSpanKind(SpanKind.CONSUMER)
            .setAttribute("messaging.system", "ibmmq")
            .setAttribute("messaging.destination", queue.baseQueueName)
            .setAttribute("messaging.destination_kind", "queue")
            .setAttribute("messaging.message_id", message.jmsMessageID)
            .setAttribute("messaging.operation", "process")
            .setParent(Tracing.extract(message))

    override fun onException(exception: JMSException) {
        logger.error("MQ ${queue.baseQueueName} failed, reconnecting...", exception)
        reconnect()
    }

    @Synchronized
    fun reconnect() {
        var attempt = 0
        val maxBackoff = 5.minutes
        while (true) {
            attempt++
            val backoff = minOf(10.seconds * attempt, maxBackoff)
            logger.info("Reconnect attempt $attempt for ${queue.baseQueueName}, backoff $backoff")
            Thread.sleep(backoff.inWholeMilliseconds)
            try {
                runCatching { close() }.onFailure {
                    logger.error("Failed to close MQ ${queue.baseQueueName} before reconnecting", it)
                }
                context = createContext()
                consumer = createConsumer()
                start()
                logger.info("Successfully reconnected MQ ${queue.baseQueueName} after $attempt attempts")
                return
            } catch (e: Exception) {
                logger.error("MQ reconnect ${queue.baseQueueName} failed, reconnecting...", e)
            }
        }
    }

    override fun start() {
        context.start()
    }

    override fun close() {
        context.use {
            consumer.close()
        }
    }
}

interface MQ {
    fun depth(queue: MQQueue): Int

    fun <T : Any> transaction(block: (JMSContext) -> T): T

    fun <T : Any> transacted(
        ctx: JMSContext,
        block: () -> T,
    ): T

    val context: JMSContext
}

class DefaultMQ(
    private val config: MQConfig,
    private val logger: Logger,
) : MQ {
    private val factory: MQConnectionFactory =
        MQConnectionFactory().apply {
            hostName = config.host
            port = config.port
            queueManager = config.manager
            channel = config.channel
            transportType = WMQConstants.WMQ_CM_CLIENT
            ccsid = JmsConstants.CCSID_UTF8
            userAuthenticationMQCSP = true
            setIntProperty(JmsConstants.JMS_IBM_ENCODING, CMQC.MQENC_NATIVE)
            setIntProperty(JmsConstants.JMS_IBM_CHARACTER_SET, JmsConstants.CCSID_UTF8)
        }

    override val context: JMSContext
        get() =
            factory.createContext(
                config.username,
                config.password,
                JMSContext.SESSION_TRANSACTED,
            )

    override fun depth(queue: MQQueue): Int {
        logger.debug("Checking queue depth for ${queue.baseQueueName}")
        return transaction { ctx ->
            ctx.createBrowser(queue).use { browse ->
                browse.enumeration.toList().size
            }
        }
    }

    override fun <T : Any> transacted(
        ctx: JMSContext,
        block: () -> T,
    ): T {
        logger.debug("MQ transaction created")

        return try {
            val result = block()

            ctx.commit()
            logger.debug("MQ transaction committed")
            result
        } catch (failure: Throwable) {
            try {
                ctx.rollback()
            } catch (rollbackFailure: Throwable) {
                if (rollbackFailure !== failure) failure.addSuppressed(rollbackFailure)
                logger.error("MQ transaction rollback failed", rollbackFailure)
            }
            logger.error("MQ transaction failed", failure)
            throw failure
        }
    }

    override fun <T : Any> transaction(block: (JMSContext) -> T): T =
        context.use { ctx ->
            transacted(ctx) {
                block(ctx)
            }
        }
}

data class MQConfig(
    val host: String,
    val port: Int,
    val channel: String,
    val manager: String,
    val username: String,
    val password: String,
)
