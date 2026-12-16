package apps.beregningsplattform.skattekort.intern

import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlin.time.toJavaDuration

import io.github.resilience4j.circuitbreaker.CircuitBreaker
import io.github.resilience4j.circuitbreaker.CircuitBreaker.State
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig
import libs.log.open

internal enum class Tilstand {
    LUKKET,
    ÅPEN,
    PRØVE,
}

internal class SkattekortUtsendingsbryter(
    private val tidskilde: TimeSource,
    private val observer: (SkattekortUtsendingshendelse) -> Unit,
) {
    private val bryter =
        CircuitBreaker.of(
            "skattekort-utsending",
            CircuitBreakerConfig
                .custom()
                .slidingWindowType(CircuitBreakerConfig.SlidingWindowType.COUNT_BASED)
                .slidingWindowSize(5)
                .minimumNumberOfCalls(5)
                .failureRateThreshold(100f)
                .waitDurationInOpenState(ÅPNINGSTID.toJavaDuration())
                .permittedNumberOfCallsInHalfOpenState(1)
                .recordResult { (it as SkattekortSenderesultat).avhengighetsfeil }
                .clock(MonotonKlokke(tidskilde.markNow()))
                .build(),
        )

    // Bare en vekkeplan for sendeløkken; det er alltid Resilience4j som avgjør om plukk er tillatt.
    private var åpnet: TimeMark? = null
    private var prøveVarslet = false

    fun prøvÅReservere(): Boolean = bryter.tryAcquirePermission()

    fun frigiReservasjon() = bryter.releasePermission()

    // Resilience4j krever at klokken har passert fristen, ikke bare nådd den.
    fun ventetid(): Duration = åpnet?.let { (ÅPNINGSTID - it.elapsedNow()).coerceAtLeast(1.milliseconds) } ?: 1.milliseconds

    fun tidspunkt(): Long = bryter.currentTimestamp

    fun startForsøk() {
        // Tillatelsen tas før plukk, men observatøren ser først prøveforsøket når en rad er klar.
        if (bryter.state == State.HALF_OPEN && !prøveVarslet) {
            prøveVarslet = true
            observer(SkattekortUtsendingshendelse.Brytertilstand(Tilstand.PRØVE))
        }
    }

    fun registrer(
        utfall: SkattekortSenderesultat,
        start: Long,
    ) {
        val før = bryter.state
        val nå = tidskilde.markNow()
        bryter.onResult(tidspunkt() - start, bryter.timestampUnit, utfall)
        val etter = bryter.state
        if (før == etter) return
        when (etter) {
            State.OPEN -> {
                åpnet = nå
                prøveVarslet = false
                open.error("Utsending av skattekortbestillinger pauset i {} sekunder: {}", ÅPNINGSTID.inWholeSeconds, utfall)
                observer(SkattekortUtsendingshendelse.Brytertilstand(Tilstand.ÅPEN))
                observer(SkattekortUtsendingshendelse.BryterÅpnet(utfall))
            }
            State.CLOSED -> {
                åpnet = null
                observer(SkattekortUtsendingshendelse.Brytertilstand(Tilstand.LUKKET))
            }
            else -> Unit
        }
    }

    private class MonotonKlokke(
        private val start: TimeMark,
        private val sone: ZoneId = ZoneOffset.UTC,
    ) : Clock() {
        override fun instant(): Instant = Instant.EPOCH.plusNanos(start.elapsedNow().inWholeNanoseconds)

        override fun getZone(): ZoneId = sone

        override fun withZone(zone: ZoneId): Clock = MonotonKlokke(start, zone)
    }

    private companion object {
        val ÅPNINGSTID = 60.seconds
    }
}
