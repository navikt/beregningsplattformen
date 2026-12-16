package apps.beregningsplattform.skattekort.intern

import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlin.time.toJavaDuration

import io.github.resilience4j.circuitbreaker.CircuitBreaker
import io.github.resilience4j.circuitbreaker.CircuitBreaker.State
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig
import io.github.resilience4j.micrometer.tagged.TaggedCircuitBreakerMetricsPublisher
import io.micrometer.core.instrument.MeterRegistry
import libs.log.open

internal class SkattekortUtsendingsbryter(
    tidskilde: TimeSource,
    private val observer: (SkattekortUtsendingshendelse) -> Unit,
    meterRegistry: MeterRegistry?,
) : AutoCloseable {
    private val metrikkpublisering = meterRegistry?.let(::TaggedCircuitBreakerMetricsPublisher)
    private val bryter =
        CircuitBreaker
            .of(
                "skattekort-utsending",
                CircuitBreakerConfig
                    .custom()
                    .slidingWindowType(CircuitBreakerConfig.SlidingWindowType.COUNT_BASED)
                    .slidingWindowSize(5)
                    .minimumNumberOfCalls(5)
                    .failureRateThreshold(100f)
                    .waitDurationInOpenState(AAPNINGSTID.toJavaDuration())
                    .permittedNumberOfCallsInHalfOpenState(1)
                    .recordResult { (it as SkattekortSenderesultat).avhengighetsfeil }
                    .clock(MonotonKlokke(tidskilde.markNow()))
                    .build(),
            ).also { metrikkpublisering?.publishMetrics(it) }

    fun proevAaReservere(): Boolean = bryter.tryAcquirePermission()

    fun frigiReservasjon() = bryter.releasePermission()

    fun tidspunkt(): Long = bryter.currentTimestamp

    fun registrer(
        utfall: SkattekortSenderesultat,
        start: Long,
    ) {
        val foer = bryter.state
        bryter.onResult(tidspunkt() - start, bryter.timestampUnit, utfall)
        if (foer != State.OPEN && bryter.state == State.OPEN) {
            open.error("Utsending av skattekortbestillinger pauset i {} sekunder: {}", AAPNINGSTID.inWholeSeconds, utfall)
            observer(SkattekortUtsendingshendelse.BryterAapnet(utfall))
        }
    }

    override fun close() {
        metrikkpublisering?.removeMetrics(bryter)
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
        val AAPNINGSTID = 60.seconds
    }
}
