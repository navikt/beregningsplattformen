package no.nav.utbetaling.beregning.oppdragsmottak.intern

import io.micrometer.core.instrument.MeterRegistry
import io.micrometer.core.instrument.Tag

import no.nav.utbetaling.beregning.oppdrag.Oppdrag
import no.nav.utbetaling.beregning.oppdragsmottak.Oppdragslytter

internal class MetricsLytter(
    private val meterRegistry: MeterRegistry,
) : Oppdragslytter {
    override fun nyttOppdrag(oppdrag: Oppdrag) {
        val typeTag =
            "oppdragstype" to
                when (oppdrag) {
                    is Oppdrag.Simulering -> "simulering"
                    is Oppdrag.UgyldigKombinasjon -> "ugyldig_kombinasjon"
                    is Oppdrag.UgyldigOppdrag -> "ugyldig_oppdrag"
                    is Oppdrag.Utbetaling -> "utbetaling"
                }

        // Hvert felt er sin egen counter
        oppdrag.metrikker.filter { it.navn == "innsendte_felt" }.flatMap { it.forekomster }.forEach { forekomst ->
            val tagsUtenFelt = forekomst.tags.minus("felt").filter { (_, verdi) -> verdi.isNotBlank() }
            val felt = forekomst.tags.getValue("felt")
            val tags = (tagsUtenFelt + typeTag).map { (navn, verdi) -> Tag.of(navn, verdi) }

            meterRegistry.counter("${MOTTAK_METRICS_NAMESPACE}_$felt", tags).increment()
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
        internal const val MOTTAK_METRICS_NAMESPACE = "beregningsplattformen_beregningsplattform_mottak"
    }
}
