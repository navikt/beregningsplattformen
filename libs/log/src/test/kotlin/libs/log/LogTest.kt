package libs.log

import java.net.InetAddress
import java.net.ServerSocket

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.LoggerContext
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.classic.spi.LoggingEvent
import ch.qos.logback.core.read.ListAppender
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import libs.log.Log
import net.logstash.logback.appender.LogstashTcpSocketAppender
import net.logstash.logback.encoder.LogstashEncoder
import org.slf4j.LoggerFactory
import org.slf4j.MDC

class LogTest :
    FunSpec({
        test("skal sende logghendelse over TCP med egendefinerte felt og æøå i meldingen") {
            val previousMdc = MDC.getCopyOfContextMap()
            val loggerContext = LoggerFactory.getILoggerFactory() as LoggerContext
            val loopback = InetAddress.getByName("127.0.0.1")
            val encoder =
                LogstashEncoder().apply {
                    context = loggerContext
                    customFields = """{"app":"lab"}"""
                }
            val appender =
                LogstashTcpSocketAppender().apply {
                    context = loggerContext
                    setEncoder(encoder)
                }
            try {
                ServerSocket(0, 1, loopback).use { server ->
                    server.soTimeout = 5_000
                    appender.addDestination("127.0.0.1:${server.localPort}")
                    appender.start()
                    server.accept().use { client ->
                        client.soTimeout = 5_000
                        MDC.put("callId", "abc-123")
                        appender.doAppend(event("tcp-test æøå"))

                        val received = client.getInputStream().bufferedReader().readLine()

                        received shouldContain "\"message\":\"tcp-test æøå\""
                        received shouldContain "\"app\":\"lab\""
                        received shouldContain "\"callId\":\"abc-123\""
                        received shouldContain "\"@timestamp\":"
                    }
                }
            } finally {
                appender.stop()
                MDC.clear()
                previousMdc?.let(MDC::setContextMap)
            }
        }

        test("skal logge feilsted offentlig og unntaket i sikkerloggen") {
            val app = LoggerFactory.getLogger("appLog") as Logger
            val secure = LoggerFactory.getLogger("secureLog") as Logger
            val previousAppLevel = app.level
            val previousSecureLevel = secure.level
            val previousMdc = MDC.getCopyOfContextMap()
            val appender = capture(app)
            val secureAppender = capture(secure)
            val error = IllegalStateException("boom")
            try {
                app.level = Level.ERROR
                secure.level = Level.ERROR
                Log.error("failed", error)

                val publicEvent = appender.list.single()
                publicEvent.formattedMessage shouldBe "failed"
                publicEvent.throwableProxy.shouldBeNull()
                publicEvent.mdcPropertyMap["location"]?.substringBefore(":") shouldBe "LogTest.kt"
                val secureEvent = secureAppender.list.single()
                secureEvent.throwableProxy.className shouldBe IllegalStateException::class.java.name
                secureEvent.throwableProxy.message shouldBe "boom"
            } finally {
                app.detachAppender(appender)
                secure.detachAppender(secureAppender)
                appender.stop()
                secureAppender.stop()
                app.level = previousAppLevel
                secure.level = previousSecureLevel
                MDC.clear()
                previousMdc?.let(MDC::setContextMap)
            }
        }

        test("skal fjerne feilsted fra MDC etter logging") {
            val previousMdc = MDC.getCopyOfContextMap()
            try {
                MDC.remove("location")

                Log.error("failed", RuntimeException())

                MDC.get("location").shouldBeNull()
            } finally {
                MDC.clear()
                previousMdc?.let(MDC::setContextMap)
            }
        }
    })

private fun event(message: String): ILoggingEvent =
    LoggingEvent(
        "test.Logger",
        LoggerFactory.getLogger("test.Logger") as Logger,
        Level.INFO,
        message,
        null,
        null,
    ).apply {
        threadName = "main"
        prepareForDeferredProcessing()
    }

private fun capture(logger: Logger): ListAppender<ILoggingEvent> =
    object : ListAppender<ILoggingEvent>() {
        override fun append(event: ILoggingEvent) {
            event.prepareForDeferredProcessing()
            super.append(event)
        }
    }.also {
        it.start()
        logger.addAppender(it)
    }
