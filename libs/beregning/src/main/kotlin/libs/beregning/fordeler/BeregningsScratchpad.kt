package libs.beregning.fordeler

import libs.beregning.DatoIntervall
import libs.beregning.Delberegningslinje
import libs.beregning.EkstraInfo
import libs.beregning.beregningsmotor.KapasitetStyring

data class BeregningsScratchpad(
    val beregninger: MutableMap<DatoIntervall, MutableList<Delberegningslinje>> = mutableMapOf(),
    val ekstraInfo: MutableSet<EkstraInfo> = mutableSetOf(),
    val erEtterbetaling: MutableMap<DatoIntervall, Boolean> = mutableMapOf(),
) {
    val kapasitetStyring: KapasitetStyring = KapasitetStyring()

    val restKapasitet get() = kapasitetStyring.current()
}
