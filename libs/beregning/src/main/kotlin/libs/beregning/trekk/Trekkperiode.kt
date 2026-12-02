package libs.beregning.trekk

import kotlinx.serialization.Serializable

import libs.beregning.BigDecimalJson
import libs.beregning.DatoIntervall
import libs.beregning.LocalDateJson
import libs.beregning.LocalDateTimeJson
import libs.beregning.structural.IdValueClass

@Serializable
data class Trekkperiode(
    val id: TrekkperiodeId? = null,
    val trekkvedtakId: Long,
    val datoFom: LocalDateJson,
    val datoTom: LocalDateJson? = null,
    val sats: BigDecimalJson,
    val satstype: SatsType,
    var feilReg: Boolean = false,
    val bruker: String,
    val tidspktReg: LocalDateTimeJson,
) {
    val periode by lazy { DatoIntervall(datoFom, datoTom) }
}

@Serializable
@JvmInline
value class TrekkperiodeId(
    override val id: Long,
) : IdValueClass
