package libs.beregning.beregningsmotor

import java.math.BigDecimal

import libs.beregning.TekstEkstraInfo

internal data class ProsentsatsMedGrunn(
    val sats: BigDecimal,
    val ekstraInfo: TekstEkstraInfo? = null,
)
