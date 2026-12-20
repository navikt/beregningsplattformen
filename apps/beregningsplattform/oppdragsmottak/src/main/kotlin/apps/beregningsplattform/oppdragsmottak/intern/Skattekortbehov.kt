package apps.beregningsplattform.oppdragsmottak.intern

import java.time.Year
import java.util.UUID

import libs.domene.identifikator.Personidentifikator
import libs.oppdrag.Opplysninger
import libs.tid.Periode
import libs.tid.Tidslinjesamling

internal fun finnSkattekortbehov(
    tidslinje: Tidslinjesamling<UUID, Opplysninger>,
    innevaerendeAar: Year,
): Set<Pair<Personidentifikator, Year>> =
    buildSet {
        tidslinje.forEach { (periode, verdier) ->
            val sisteAar = (periode as? Periode.LukketPeriode)?.tom?.year ?: innevaerendeAar.value
            verdier.values.forEach { opplysninger ->
                val fnr =
                    opplysninger.gjelder?.opplysning as? Personidentifikator
                        ?: error("Betalingssegment mangler personidentifikator")
                (periode.fom.year..sisteAar).forEach { aar ->
                    add(fnr to Year.of(aar))
                }
            }
        }
    }
