package libs.beregning.fordeler

import libs.beregning.aktoer.AktoerId

data class LinjeGroupKey(
    val utbetalesTilId: AktoerId?,
    val kid: String?,
)
