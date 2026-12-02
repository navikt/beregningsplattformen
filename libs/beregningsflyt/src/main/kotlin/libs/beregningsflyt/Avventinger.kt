package libs.beregningsflyt

import libs.beregning.EkstraInfo
import libs.beregning.EkstraInfoDsl.verdi
import libs.beregning.TekstEkstraInfo
import libs.beregning.dataklasser.BeregningsStatus
import libs.beregning.dataklasser.BeregningsStatusflagg
import libs.beregning.fordeler.BeregningsSegment
import libs.oppdrag.Avventingsårsak

internal object Avventinger {
    // Legger til avventing på et BeregningsSegment slik beregningsmotoren forventer det.
    internal fun BeregningsSegment.medAvventing(avventingsårsak: Avventingsårsak): BeregningsSegment {
        val (datoOverføres, kodeÅrsak, beregningsStatusflagg) =
            when (avventingsårsak) {
                is Avventingsårsak.Avregning -> Triple(avventingsårsak.til, "AVAV", BeregningsStatusflagg.MANUELL)
                is Avventingsårsak.Refusjonskrav -> Triple(avventingsårsak.til, "AVRK", BeregningsStatusflagg.DATOSTYRT)
            }

        val medAvventing =
            copy(
                avventStatus = BeregningsStatus.AVVENT,
                avventOverfoeres = datoOverføres,
            )
        medAvventing.beregningsStatusflagg.add(beregningsStatusflagg)
        medAvventing.ekstraInfo.add(
            TekstEkstraInfo(
                grunn = EkstraInfo.Reasons.AVVENT,
                verdier =
                    mapOf(
                        "kodeArsak" verdi kodeÅrsak,
                        "datoOverfores" verdi (datoOverføres?.toString() ?: "ikke satt — krever manuell reaktivering"),
                    ),
            ),
        )

        return medAvventing
    }
}
