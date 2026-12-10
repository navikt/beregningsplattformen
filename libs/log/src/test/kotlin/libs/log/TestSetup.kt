package libs.log

import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.LoggerContext
import ch.qos.logback.classic.joran.JoranConfigurator
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.OutputStreamAppender
import ch.qos.logback.core.read.ListAppender
import io.kotest.matchers.collections.shouldBeUnique
import io.kotest.matchers.ints.shouldBeLessThanOrEqual
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import org.slf4j.MDC
import tools.jackson.databind.json.JsonMapper

internal data class LogEvents(
    val open: ILoggingEvent?,
    val sensitive: ILoggingEvent?,
    val audit: ILoggingEvent?,
    val other: ILoggingEvent?,
)

/**
 * Laster logback-base.xml i en egen LoggerContext og bytter hver appender på root
 * med en ListAppender som har de samme filtrene. Da testes markørrutingen slik den er konfigurert.
 * `it` i blokken er loggeren som skal wrappes. Blokken skal logge én gang,
 * og hver appender kan da få høyst én hendelse.
 */
internal fun loggingEventTest(block: (Logger) -> Unit): LogEvents {
    val hendelser = fangHendelser(ekstraKonfig = "", block)
    hendelser.keys shouldBe setOf("openLog", "sensitiveLog", "auditLog", "otherLog")
    return hendelser.tilLogEvents()
}

/**
 * Som [loggingEventTest], men loggeren i blokken har forceSensitiveLog koblet på med `additivity="false"`,
 * slik kommentaren i logback-base.xml viser. Ingenting skal da gå videre til root-appenderne.
 */
internal fun forceSensitiveLogTest(block: (Logger) -> Unit): ILoggingEvent? {
    val hendelser =
        fangHendelser(
            ekstraKonfig = """<logger name="test" additivity="false"><appender-ref ref="forceSensitiveLog"/></logger>""",
            block,
        )
    hendelser.keys shouldBe setOf("openLog", "sensitiveLog", "auditLog", "otherLog", "forceSensitiveLog")
    hendelser.tilLogEvents() shouldBe LogEvents(null, null, null, null)
    return hendelser.getValue("forceSensitiveLog")
}

private fun Map<String, ILoggingEvent?>.tilLogEvents() =
    LogEvents(
        open = getValue("openLog"),
        sensitive = getValue("sensitiveLog"),
        audit = getValue("auditLog"),
        other = getValue("otherLog"),
    )

/**
 * Bytter hver appender på alle loggere med en ListAppender som har de samme filtrene,
 * kjører blokken og gir hendelsen hver appender fikk, med appendernavnet som nøkkel.
 */
private fun fangHendelser(
    ekstraKonfig: String,
    block: (Logger) -> Unit,
): Map<String, ILoggingEvent?> {
    val context = logbackBaseContext(ekstraKonfig)
    try {
        val appendere =
            context.loggerList.flatMap { logger ->
                logger.iteratorForAppenders().asSequence().toList().map { ekte ->
                    logger.detachAppender(ekte)
                    ekte.stop()
                    object : ListAppender<ILoggingEvent>() {
                        // MDC leses ellers først ved assert, etter at wrapperen har gjenopprettet den
                        override fun append(event: ILoggingEvent) {
                            event.prepareForDeferredProcessing()
                            super.append(event)
                        }
                    }.apply {
                        this.context = context
                        name = ekte.name
                        ekte.copyOfAttachedFiltersList.forEach(::addFilter)
                        start()
                        logger.addAppender(this)
                    }
                }
            }
        appendere.map { it.name }.shouldBeUnique()
        block(context.getLogger("test"))

        return appendere.associate { appender ->
            appender.name to
                appender.list
                    .also { it.size shouldBeLessThanOrEqual 1 }
                    .singleOrNull()
        }
    } finally {
        context.stop()
    }
}

/**
 * Som [loggingEventTest], men koder hendelsen i otherLog med encoderen fra logback-base.xml.
 * Gir det som faktisk skrives til stdout, der stack trace og MDC-felter er filtrert bort.
 */
internal fun otherLogJsonTest(block: (Logger) -> Unit): Map<*, *> {
    val hendelse =
        loggingEventTest(block).let {
            it.copy(other = null) shouldBe LogEvents(null, null, null, null)
            it.other.shouldNotBeNull()
        }
    val context = logbackBaseContext()
    try {
        @Suppress("UNCHECKED_CAST")
        val otherLog = context.getLogger(Logger.ROOT_LOGGER_NAME).getAppender("otherLog") as OutputStreamAppender<ILoggingEvent>
        return JsonMapper().readValue(otherLog.encoder.encode(hendelse), Map::class.java)
    } finally {
        context.stop()
    }
}

private fun logbackBaseContext(ekstraKonfig: String = "") =
    LoggerContext().apply {
        mdcAdapter = MDC.getMDCAdapter()
        JoranConfigurator().also { it.context = this }.doConfigure(
            """<configuration><include resource="logback-base.xml"/>$ekstraKonfig</configuration>""".byteInputStream(),
        )
    }
