package libs.beregning.trekk

import kotlinx.serialization.Serializable

import libs.beregning.LocalDateTimeJson

@Serializable
data class Trekktype(
    val kodeTrekktype: String,
    val beskrivelse: String,
    val prioritet: String,
    val kodeKlasseTrekk: String,
    val kodeTrekkategori: String,
    val reduserSkattegr: Boolean,
    val kodeOppgjoerstype: String,
    val kodeKlasseOppgj: String,
    val belopsgrense: Long,
    val bruker: String,
    val tidspktEndret: LocalDateTimeJson,
    val trekkberegningstype: Trekkberegningstype,
)
