package apps.beregningsplattform.oppdragsmottak.intern

import io.micrometer.core.instrument.MeterRegistry
import io.micrometer.core.instrument.Tag
import libs.beregningcontext.BeregningContext
import libs.oppdrag.Innsending

internal class MetricsLytter(
    private val meterRegistry: MeterRegistry,
) : InternOppdragslytter {
    override fun nyttOppdrag(
        context: BeregningContext,
        bevis: Bevis,
        innsending: Innsending,
    ) {
        val typeTag =
            "oppdragstype" to
                when (innsending) {
                    is Innsending.Simulering -> "simulering"
                    is Innsending.UgyldigInnsending -> "ugyldig_oppdrag"
                    is Innsending.Utbetaling -> "utbetaling"
                }

        // En counter per metrikk, feltene i innsendte_felt er en tag istedenfor en egen counter
        innsending.metrikker.forEach { metrikk ->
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
