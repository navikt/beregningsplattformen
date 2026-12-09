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

internal class SensitivLogwrapper(
    delegate: Logger,
) : Logwrapper(delegate) {
    override fun logg(
        message: String,
        throwable: Throwable?,
        arguments: List<Any?>,
        keyValuePairs: List<KeyValuePair>,
        builder: (arguments: List<Any?>, keyValuePairs: List<KeyValuePair>) -> LoggingEventBuilder,
    ) = logg(message, throwable) { builder(arguments, keyValuePairs) }

    internal companion object {
        private val sensitivMarker = MarkerFactory.getMarker("SENSITIV_LOGG")

        fun logg(
            message: String,
            throwable: Throwable?,
            builder: () -> LoggingEventBuilder,
        ) {
            builder().addMarker(sensitivMarker).setCause(throwable).log(message)
        }
    }
}

internal class AapenLogwrapper(
    delegate: Logger,
    private val tillatteMdcFelter: Set<String>,
) : Logwrapper(delegate) {
    override fun logg(
        message: String,
        throwable: Throwable?,
        arguments: List<Any?>,
        keyValuePairs: List<KeyValuePair>,
        builder: (arguments: List<Any?>, keyValuePairs: List<KeyValuePair>) -> LoggingEventBuilder,
    ) {
        // Throwable.toString() inneholder e.message, som kan ha personopplysninger
        val aapneArgumenter = arguments.map(::skjulFeil)
        val aapneKeyValuePairs = keyValuePairs.map { KeyValuePair(it.key, skjulFeil(it.value)) }
        val harSkjulteFeil = arguments.any { it is Throwable } || keyValuePairs.any { it.value is Throwable }
        val skalLoggeSensitivt = throwable != null || harSkjulteFeil

        val foer = MDC.getCopyOfContextMap().orEmpty()
        MDC.setContextMap(foer.filterKeys { it in tillatteMdcFelter || it in DefaultTillatteMdcFelter })
        try {
            builder(aapneArgumenter, aapneKeyValuePairs).addMarker(aapenMarker).log(
                when {
                    throwable != null -> "$message (se sensitiv logg for detaljer om ${throwable.klassenavn()})"
                    skalLoggeSensitivt -> "$message (se sensitiv logg for detaljer)"
                    else -> message
                },
            )
        } finally {
            MDC.setContextMap(foer)
        }
        if (skalLoggeSensitivt) {
            SensitivLogwrapper.logg(message, throwable) { builder(arguments, keyValuePairs) }
        }
    }

    private companion object {
        private val aapenMarker = MarkerFactory.getMarker("AAPEN_LOGG")

        private fun Throwable.klassenavn(): String = this::class.simpleName ?: javaClass.name

        private fun skjulFeil(verdi: Any?): Any? = if (verdi is Throwable) "<${verdi.klassenavn()}>" else verdi

        private val DefaultTillatteMdcFelter =
            setOf(
                "trace_flags",
                "span_id",
                "trace_id",
            )
    }
}

internal sealed class Logwrapper(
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
    ) = logg(
        level = level,
        message = messagePattern,
        arguments = arguments.orEmpty(),
        throwable = throwable,
        markers = listOfNotNull(marker),
        keyValuePairs = emptyList(),
    )

    // Fluent-API-et gir null for markers, argumenter og key-value-par når de ikke er satt
    override fun log(event: LoggingEvent) =
        logg(
            level = event.level,
            message = event.message,
            arguments = event.argumentArray.orEmpty(),
            throwable = event.throwable,
            markers = event.markers.orEmpty(),
            keyValuePairs = event.keyValuePairs.orEmpty(),
        )

    private fun logg(
        level: Level,
        message: String?,
        arguments: Array<out Any?>,
        markers: List<Marker>,
        throwable: Throwable?,
        keyValuePairs: List<KeyValuePair>,
    ) {
        // Samme konvensjon som SLF4J: et Throwable som siste argument er cause
        val sisteArgumentSomCause = if (throwable == null) arguments.lastOrNull() as? Throwable else null
        logg(
            message = message ?: "<ingen melding>",
            throwable = throwable ?: sisteArgumentSomCause,
            arguments = if (sisteArgumentSomCause != null) arguments.dropLast(1) else arguments.toList(),
            keyValuePairs = keyValuePairs,
        ) { argumenter, keyValuePairs ->
            delegate
                .atLevel(level)
                .apply { markers.forEach(this::addMarker) }
                .apply { argumenter.forEach(this::addArgument) }
                .apply { keyValuePairs.forEach { keyValuePair -> this.addKeyValue(keyValuePair.key, keyValuePair.value) } }
        }
    }

    protected abstract fun logg(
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
