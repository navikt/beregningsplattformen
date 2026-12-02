package libs.beregning

import kotlinx.serialization.Contextual
import kotlinx.serialization.Serializable

import libs.beregning.LocalDateJson
import libs.beregning.LocalDateTimeJson
import libs.beregning.aktoer.AktoerId
import libs.beregning.dataklasser.BeregningsStatus
import libs.beregning.dataklasser.BeregningsStatusflagg
import libs.beregning.ekstern.BeregningsKilde
import libs.beregning.structural.IdValueClass
import libs.beregning.trekk.FagomraadeKode

@Serializable
data class Beregning(
    val id: BeregningId? = null,
    // TODO: Dette er en peker til oppdrag z sin id. Det bør være klarere. Rename?
    val eksternRef: Long? = null,
    val periode: DatoIntervall,
    val konto: String,
    @Contextual val overfoeres: LocalDateJson?,
    val fagomraade: FagomraadeKode,
    val gjelder: AktoerId,
    @Contextual val beregnet: LocalDateTimeJson,
    val delberegning: List<Delberegning>,
    val utbetalesTil: AktoerId? = null,
    val kid: String? = null,
    val status: BeregningsStatus = BeregningsStatus.BEREGNET,
    val statusflagg: List<BeregningsStatusflagg> = emptyList(),
    val gyldig: Boolean? = true,
    val kilde: BeregningsKilde = BeregningsKilde.POC,
    val ekstraInfo: Set<EkstraInfo> = emptySet(),
)

@Serializable
@JvmInline
value class BeregningId(
    override val id: Long,
) : IdValueClass
