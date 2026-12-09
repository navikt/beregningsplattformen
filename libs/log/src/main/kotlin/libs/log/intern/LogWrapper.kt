package libs.log.intern

import org.slf4j.Logger
import org.slf4j.MDC
import org.slf4j.Marker
import org.slf4j.MarkerFactory
import org.slf4j.event.KeyValuePair
import org.slf4j.event.Level
import org.slf4j.event.LoggingEvent
import org.slf4j.helpers.AbstractLogger
import org.slf4j.spi.LoggingEventAware
import org.slf4j.spi.LoggingEventBuilder

internal class SensitiveLogWrapper(
    delegate: Logger,
) : LogWrapper(delegate) {
    override fun log(
        message: String,
        throwable: Throwable?,
        arguments: List<Any?>,
        keyValuePairs: List<KeyValuePair>,
        builder: (arguments: List<Any?>, keyValuePairs: List<KeyValuePair>) -> LoggingEventBuilder,
    ) = log(message, throwable) { builder(arguments, keyValuePairs) }

    internal companion object {
        private val sensitiveMarker = MarkerFactory.getMarker("SENSITIVE_LOG")

        fun log(
            message: String,
            throwable: Throwable?,
            builder: () -> LoggingEventBuilder,
        ) {
            builder().addMarker(sensitiveMarker).setCause(throwable).log(message)
        }
    }
}

internal class OpenLogWrapper(
    delegate: Logger,
    private val allowedMdcFields: Set<String>,
) : LogWrapper(delegate) {
    override fun log(
        message: String,
        throwable: Throwable?,
        arguments: List<Any?>,
        keyValuePairs: List<KeyValuePair>,
        builder: (arguments: List<Any?>, keyValuePairs: List<KeyValuePair>) -> LoggingEventBuilder,
    ) {
        // Throwable.toString() inneholder e.message, som kan ha personopplysninger
        val openArguments = arguments.map(::maskThrowable)
        val openKeyValuePairs = keyValuePairs.map { KeyValuePair(it.key, maskThrowable(it.value)) }
        val hasMaskedThrowables = arguments.any { it is Throwable } || keyValuePairs.any { it.value is Throwable }
        val shouldLogSensitive = throwable != null || hasMaskedThrowables

        val before = MDC.getCopyOfContextMap().orEmpty()
        MDC.setContextMap(before.filterKeys { it in allowedMdcFields || it in DefaultAllowedMdcFields })
        try {
            builder(openArguments, openKeyValuePairs).addMarker(openMarker).log(
                when {
                    throwable != null -> "$message (se sensitiv logg for detaljer om ${throwable.className()})"
                    shouldLogSensitive -> "$message (se sensitiv logg for detaljer)"
                    else -> message
                },
            )
        } finally {
            MDC.setContextMap(before)
        }
        if (shouldLogSensitive) {
            SensitiveLogWrapper.log(message, throwable) { builder(arguments, keyValuePairs) }
        }
    }

    private companion object {
        private val openMarker = MarkerFactory.getMarker("OPEN_LOG")

        private fun Throwable.className(): String = this::class.simpleName ?: javaClass.name

        private fun maskThrowable(value: Any?): Any? = if (value is Throwable) "<${value.className()}>" else value

        private val DefaultAllowedMdcFields =
            setOf(
                "trace_flags",
                "span_id",
                "trace_id",
            )
    }
}

internal sealed class LogWrapper(
    protected val delegate: Logger,
) : AbstractLogger(),
    LoggingEventAware {
    init {
        name = delegate.name
    }

    override fun handleNormalizedLoggingCall(
        level: Level,
        marker: Marker?,
        messagePattern: String?,
        arguments: Array<out Any?>?,
        throwable: Throwable?,
    ) = log(
        level = level,
        message = messagePattern,
        arguments = arguments.orEmpty(),
        throwable = throwable,
        markers = listOfNotNull(marker),
        keyValuePairs = emptyList(),
    )

    // Fluent-API-et gir null for markers, argumenter og key-value-par når de ikke er satt
    override fun log(event: LoggingEvent) =
        log(
            level = event.level,
            message = event.message,
            arguments = event.argumentArray.orEmpty(),
            throwable = event.throwable,
            markers = event.markers.orEmpty(),
            keyValuePairs = event.keyValuePairs.orEmpty(),
        )

    private fun log(
        level: Level,
        message: String?,
        arguments: Array<out Any?>,
        markers: List<Marker>,
        throwable: Throwable?,
        keyValuePairs: List<KeyValuePair>,
    ) {
        // Samme konvensjon som SLF4J: et Throwable som siste argument er cause
        val lastArgumentAsCause = if (throwable == null) arguments.lastOrNull() as? Throwable else null
        log(
            message = message ?: "<ingen melding>",
            throwable = throwable ?: lastArgumentAsCause,
            arguments = if (lastArgumentAsCause != null) arguments.dropLast(1) else arguments.toList(),
            keyValuePairs = keyValuePairs,
        ) { args, keyValuePairs ->
            delegate
                .atLevel(level)
                .apply { markers.forEach(this::addMarker) }
                .apply { args.forEach(this::addArgument) }
                .apply { keyValuePairs.forEach { keyValuePair -> this.addKeyValue(keyValuePair.key, keyValuePair.value) } }
        }
    }

    protected abstract fun log(
        message: String,
        throwable: Throwable?,
        arguments: List<Any?>,
        keyValuePairs: List<KeyValuePair>,
        builder: (arguments: List<Any?>, keyValuePairs: List<KeyValuePair>) -> LoggingEventBuilder,
    )

    override fun getFullyQualifiedCallerName(): String? = null

    override fun isTraceEnabled() = delegate.isTraceEnabled

    override fun isTraceEnabled(marker: Marker?) = delegate.isTraceEnabled(marker)

    override fun isDebugEnabled() = delegate.isDebugEnabled

    override fun isDebugEnabled(marker: Marker?) = delegate.isDebugEnabled(marker)

    override fun isInfoEnabled() = delegate.isInfoEnabled

    override fun isInfoEnabled(marker: Marker?) = delegate.isInfoEnabled(marker)

    override fun isWarnEnabled() = delegate.isWarnEnabled

    override fun isWarnEnabled(marker: Marker?) = delegate.isWarnEnabled(marker)

    override fun isErrorEnabled() = delegate.isErrorEnabled

    override fun isErrorEnabled(marker: Marker?) = delegate.isErrorEnabled(marker)
}
