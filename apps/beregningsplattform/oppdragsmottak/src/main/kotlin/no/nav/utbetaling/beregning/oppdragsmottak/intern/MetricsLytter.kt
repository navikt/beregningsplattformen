package no.nav.utbetaling.beregning.oppdragsmottak.intern

import io.micrometer.core.instrument.MeterRegistry
import io.micrometer.core.instrument.Tag
import libs.oppdrag.Oppdrag

internal class MetricsLytter(
    private val meterRegistry: MeterRegistry,
) : InternOppdragslytter {
    override suspend fun nyttOppdrag(
        innsending: Innsending,
        oppdrag: Oppdrag,
    ) {
        val typeTag =
            "oppdragstype" to
                when (oppdrag) {
                    is Oppdrag.Simulering -> "simulering"
                    is Oppdrag.UgyldigKombinasjon -> "ugyldig_kombinasjon"
                    is Oppdrag.UgyldigOppdrag -> "ugyldig_oppdrag"
                    is Oppdrag.Utbetaling -> "utbetaling"
                }

        // En counter per metrikk, feltene i innsendte_felt er en tag istedenfor en egen counter
        oppdrag.metrikker.forEach { metrikk ->
            metrikk.forekomster.forEach { forekomst ->
                val tags = (forekomst.tags + typeTag + modulTag).map { (navn, verdi) -> Tag.of(navn, verdi) }
                meterRegistry.counter(metrikk.navn, tags).increment()
            }
        }
    }

    companion object {
        private val modulTag = "modul" to "oppdragsmottak"
    }
}
