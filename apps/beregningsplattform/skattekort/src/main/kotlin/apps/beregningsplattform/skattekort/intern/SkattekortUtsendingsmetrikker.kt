package apps.beregningsplattform.skattekort.intern

import java.util.concurrent.atomic.AtomicReference

import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.delay

import io.micrometer.core.instrument.Gauge
import io.micrometer.core.instrument.MeterRegistry

internal class SkattekortUtsendingsmetrikker(
    registry: MeterRegistry,
) {
    private val forsoek =
        SkattekortSenderesultat.entries.associateWith {
            registry.counter("skattekort.utsending.forsok", "utfall", it.name.lowercase())
        }
    private val httpOmforsoek = registry.counter("skattekort.utsending.http.omforsok")
    private val aapninger =
        SkattekortSenderesultat.entries.filter { it.avhengighetsfeil }.associateWith {
            registry.counter("skattekort.utsending.bryter.apnet", "utfall", it.name.lowercase())
        }
    private val databasefeil =
        Databaseoperasjon.entries.associateWith {
            registry.counter("skattekort.utsending.databasefeil", "operasjon", it.metrikkverdi)
        }
    private val koestatus = AtomicReference<SkattekortKoestatus?>()

    init {
        Gauge
            .builder("skattekort.utsending.ko.antall", koestatus) { it.get()?.antall?.toDouble() ?: Double.NaN }
            .register(registry)
        Gauge
            .builder("skattekort.utsending.ko.eldste", koestatus) { it.get()?.eldsteSekunder ?: Double.NaN }
            .baseUnit("seconds")
            .register(registry)
    }

    fun registrer(hendelse: SkattekortUtsendingshendelse) {
        when (hendelse) {
            is SkattekortUtsendingshendelse.Forsoek -> forsoek.getValue(hendelse.utfall).increment()
            is SkattekortUtsendingshendelse.BryterAapnet -> aapninger.getValue(hendelse.utfall).increment()
            is SkattekortUtsendingshendelse.Databasefeil -> databasefeil.getValue(hendelse.operasjon).increment()
        }
    }

    fun registrerHttpOmforsoek() {
        httpOmforsoek.increment()
    }

    suspend fun oppdaterKoestatus(hentKoestatus: suspend () -> SkattekortKoestatus?) {
        while (true) {
            koestatus.set(hentKoestatus())
            delay(30.seconds)
        }
    }
}
