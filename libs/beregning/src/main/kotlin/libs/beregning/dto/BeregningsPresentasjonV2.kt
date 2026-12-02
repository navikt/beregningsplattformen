package libs.beregning.dto

import java.math.BigDecimal

import kotlinx.serialization.Serializable

import libs.beregning.Beregning
import libs.beregning.BeregningId
import libs.beregning.BigDecimalJson
import libs.beregning.DatoIntervall
import libs.beregning.EkstraInfo
import libs.beregning.LocalDateJson
import libs.beregning.LocalDateTimeJson
import libs.beregning.aktoer.AktoerId
import libs.beregning.dataklasser.BeregningsStatus
import libs.beregning.dataklasser.BeregningsStatusflagg
import libs.beregning.trekk.FagomraadeKode

@Serializable
data class BeregningsPresentasjonV2(
    val id: BeregningId? = null,
    val periode: DatoIntervall,
    val status: BeregningsStatus = BeregningsStatus.BEREGNET,
    val statusflagg: List<BeregningsStatusflagg> = emptyList(),
    val overfoeres: LocalDateJson? = null,
    val fagomraade: FagomraadeKode,
    val gjelder: AktoerId,
    val beregnet: LocalDateTimeJson,
    val utbetalesTil: AktoerId? = null,
    val delberegninger: List<DelBeregningsPresentasjonV2> = emptyList(),
    val beloepTilUtbetaling: BigDecimalJson = BigDecimal.ZERO,
    val ekstraInfo: Set<EkstraInfo> = emptySet(),
) {
    constructor(beregning: Beregning) : this(
        id = beregning.id,
        periode = beregning.periode,
        status = beregning.status,
        statusflagg = beregning.statusflagg,
        overfoeres = beregning.overfoeres,
        fagomraade = beregning.fagomraade,
        gjelder = beregning.gjelder,
        beregnet = beregning.beregnet,
        utbetalesTil = beregning.utbetalesTil,
        delberegninger = beregning.delberegning.map(::DelBeregningsPresentasjonV2),
        beloepTilUtbetaling = beregning.delberegning.sumOf { it.sum },
        ekstraInfo = beregning.ekstraInfo,
    )
}
