package libs.beregning.fordeler

import libs.beregning.trekk.TrekkperiodeId

data class SatsBoetteId(
    val id: TrekkperiodeId,
    val boette: String,
)
