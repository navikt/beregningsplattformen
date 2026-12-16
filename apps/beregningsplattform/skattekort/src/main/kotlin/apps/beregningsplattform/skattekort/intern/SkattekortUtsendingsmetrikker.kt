package apps.beregningsplattform.skattekort.intern

import java.util.concurrent.atomic.AtomicReference

import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.delay

import io.micrometer.core.instrument.Gauge
import io.micrometer.core.instrument.MeterRegistry

internal class SkattekortUtsendingsmetrikker(
    registry: MeterRegistry,
) {
    private val forsøk =
        SkattekortSenderesultat.entries.associateWith {
            registry.counter("skattekort.utsending.forsok", "utfall", it.name.lowercase())
        }
    private val httpOmforsøk = registry.counter("skattekort.utsending.http.omforsok")
    private val åpninger =
        SkattekortSenderesultat.entries.filter { it.avhengighetsfeil }.associateWith {
            registry.counter("skattekort.utsending.bryter.apnet", "utfall", it.name.lowercase())
        }
    private val hoppetOver = registry.counter("skattekort.utsending.bryter.hoppet.over")
    private val databasefeil =
        Databaseoperasjon.entries.associateWith {
            registry.counter("skattekort.utsending.databasefeil", "operasjon", it.name.lowercase())
        }
    private val tilstand = AtomicReference(Tilstand.LUKKET)
    private val køstatus = AtomicReference<SkattekortKoestatus?>()

    init {
        for (verdi in Tilstand.entries) {
            Gauge
                .builder("skattekort.utsending.bryter.tilstand", tilstand) { if (it.get() == verdi) 1.0 else 0.0 }
                .tag("tilstand", verdi.name.lowercase())
                .register(registry)
        }
        Gauge
            .builder("skattekort.utsending.ko.antall", køstatus) { it.get()?.antall?.toDouble() ?: Double.NaN }
            .register(registry)
        Gauge
            .builder("skattekort.utsending.ko.eldste", køstatus) { it.get()?.eldsteSekunder ?: Double.NaN }
            .baseUnit("seconds")
            .register(registry)
    }

    fun registrer(hendelse: SkattekortUtsendingshendelse) {
        when (hendelse) {
            is SkattekortUtsendingshendelse.Forsøk -> forsøk.getValue(hendelse.utfall).increment()
            is SkattekortUtsendingshendelse.Brytertilstand -> tilstand.set(hendelse.tilstand)
            is SkattekortUtsendingshendelse.BryterÅpnet -> åpninger.getValue(hendelse.utfall).increment()
            SkattekortUtsendingshendelse.BryterHoppetOver -> hoppetOver.increment()
            is SkattekortUtsendingshendelse.Databasefeil -> databasefeil.getValue(hendelse.operasjon).increment()
        }
    }

    fun registrerHttpOmforsøk() {
        httpOmforsøk.increment()
    }

    suspend fun oppdaterKøstatus(hentKøstatus: suspend () -> SkattekortKoestatus?) {
        while (true) {
            køstatus.set(hentKøstatus())
            delay(30.seconds)
        }
    }
}
