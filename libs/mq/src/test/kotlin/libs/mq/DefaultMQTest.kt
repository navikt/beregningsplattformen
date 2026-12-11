package libs.mq

import java.util.concurrent.LinkedBlockingQueue

import com.ibm.mq.jakarta.jms.MQQueue
import io.kotest.core.spec.style.FunSpec
import io.opentelemetry.api.trace.Span
import io.opentelemetry.api.trace.SpanContext
import io.opentelemetry.api.trace.TraceFlags
import io.opentelemetry.api.trace.TraceState
import io.opentelemetry.api.trace.propagation.W3CTraceContextPropagator
import io.opentelemetry.context.Context
import jakarta.jms.JMSContext
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.slf4j.event.Level
import org.slf4j.event.SubstituteLoggingEvent
import org.slf4j.helpers.NOPLogger
import org.slf4j.helpers.SubstituteLogger

private val w3c = W3CTraceContextPropagator.getInstance()

internal class DefaultMQTest :
    FunSpec({
        val mq = FakeMQ()
        val replyQueue = MQQueue("reply")
        val consumer = FakeConsumerService(mq, replyQueue)
        val producer = DefaultMQProducer(mq, replyQueue, NOPLogger.NOP_LOGGER)

        afterEach {
            consumer.close()
        }

        test("transaksjonsfeil sender unntaket separat fra loggmeldingen") {
            val events = LinkedBlockingQueue<SubstituteLoggingEvent>()
            val logger = SubstituteLogger("test.mq", events, false)
            val defaultMQ = DefaultMQ(MQConfig("localhost", 1414, "TEST", "TEST", "test", "test"), logger)
            val context =
                object : JMSContext by JMSContextFake() {
                    override fun rollback() {}
                }
            val failure = IllegalStateException("Sensitiv detalj")

            val thrown =
                assertThrows(IllegalStateException::class.java) {
                    defaultMQ.transacted(context) { throw failure }
                }

            val event = events.single { it.level == Level.ERROR }
            assertEquals("MQ transaction failed", event.message)
            assertSame(failure, event.throwable)
            assertSame(failure, thrown)
        }

        test("extract leser W3C traceparent fra egenskapene på JMS-meldingen") {
            val message =
                TextMessageFake("<xml/>").apply {
                    properties["traceparent"] = "00-9b9920adecbf10c23c1af5194d60cd05-bfb9d59c8613ccf9-01"
                }

            val spanContext = Span.fromContext(Tracing.extract(message, Context.root(), w3c)).spanContext

            assertEquals("9b9920adecbf10c23c1af5194d60cd05", spanContext.traceId)
            assertEquals("bfb9d59c8613ccf9", spanContext.spanId)
            assertTrue(spanContext.isRemote)
        }

        test("extract uten traceparent beholder foreldrekonteksten") {
            val spanContext = Span.fromContext(Tracing.extract(TextMessageFake("<xml/>"), Context.root(), w3c)).spanContext

            assertFalse(spanContext.isValid)
        }

        test("inject skriver traceparent som extract leser tilbake") {
            val parent =
                SpanContext.createFromRemoteParent(
                    "9b9920adecbf10c23c1af5194d60cd05",
                    "bfb9d59c8613ccf9",
                    TraceFlags.getSampled(),
                    TraceState.getDefault(),
                )
            val message = TextMessageFake("<xml/>")

            Tracing.inject(message, Context.root().with(Span.wrap(parent)), w3c)

            assertEquals("00-9b9920adecbf10c23c1af5194d60cd05-bfb9d59c8613ccf9-01", message.properties["traceparent"])
            assertEquals(parent.traceId, Span.fromContext(Tracing.extract(message, Context.root(), w3c)).spanContext.traceId)
        }

        test("leverer alle fire meldingene til den registrerte lytteren") {
            assertEquals(0, FakeConsumerService.received.size)

            mq.fakeReply(replyQueue) {
                it
            }

            producer.produce("<xml>test1</xml>") {
                jmsReplyTo = MQQueue("reply")
            }
            producer.produce("<xml>test2</xml>") {
                jmsReplyTo = MQQueue("reply")
            }
            producer.produce("<xml>test3</xml>") {
                jmsReplyTo = MQQueue("reply")
            }
            producer.produce("<xml>test4</xml>") {
                jmsReplyTo = MQQueue("reply")
            }

            assertEquals(4, FakeConsumerService.received.size)
        }
    })
