package libs.beregning.trekk

import kotlinx.serialization.Serializable

import libs.beregning.LocalDateTimeJson
import libs.beregning.structural.IdValueClass

@Serializable
data class TrekkFagomraade(
    val id: TrekkFagomraadeId? = null,
    val trekkvedtakId: Long,
    val fagomraadeKode: FagomraadeKode,
    val aktiv: Boolean, // true hvis trekkvedtaket er benyttet i fagomraadet
    val tidspktReg: LocalDateTimeJson,
)

@Serializable
@JvmInline
value class TrekkFagomraadeId(
    override val id: Long,
) : IdValueClass
