package no.nav.utbetaling.beregning.beregningsmottak

import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalDateTime

import kotlinx.serialization.Contextual
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonTransformingSerializer

@Serializable
internal data class StormaskinberegningsMelding(
    val lockRequest: LockRequest? = null,
    @SerialName("unlockRequest")
    val unlockId: Long? = null,
    val lockId: Long? = null,
    @SerialName("beregningsdata")
    @Serializable(with = BeregningsdataListOrObjectSerializer::class)
    val beregninger: List<Beregningsdata>? = null,
    @SerialName("korrigeringsdata")
    val korrigerteBeregninger: Korrigeringsdata? = null,
)

@Serializable
internal data class LockRequest(
    val system: String,
    val offnr: String? = null,
)

@Serializable
data class Beregningsdata(
    val beregningsId: Long,
    val oppdragGjelder: String,
    @Contextual
    val tidsPktReg: LocalDateTime,
    @SerialName("detaljer")
    val beregningsdetaljer: Detaljer,
)

@Serializable
data class Detaljer(
    @SerialName("detalj")
    val beregningsdetalj: List<Detalj>,
)

@Serializable
data class Detalj(
    val stoppnivaaId: Long,
    val kodeFagomraade: String,
    @Contextual
    val fomDato: LocalDate,
    @Contextual
    val tomDato: LocalDate,
    val trekkvedtakId: Long? = null,
    val fagsystemId: String,
    val ventestatus: String,
    @Contextual
    val datoOverfores: LocalDate,
    val utbetalesTil: String,
    val typeSkatt: String? = null, // tabell eller prosent
    val skattesats: String? = null, // tabellnummer eller prosentverdi
    val delytelseId: String? = null,
    val linjenr: Int,
    val trekkType: String? = null, // feks FRIB for fribeløp, FSKT for forskudds-skattetrekk etc
    @Contextual
    val belop: BigDecimal,
    @Contextual
    val antall: BigDecimal? = null, // antallet dager for ytelser og dag-refusjonstrekk
    @Contextual
    val sats: BigDecimal? = null,
    val typeSats: String? = null, // DAG,DAG7,14DG,UKE,MND,LOPD,LOPM,LOPP,SALD,SALM,SALP,ENG
)

@Serializable
data class Korrigeringsdata(
    @SerialName("detaljerKorr")
    val korrigeringsdetaljer: DetaljerKorr,
)

@Serializable
data class DetaljerKorr(
    @SerialName("detaljKorr")
    val korrigeringsdetalj: List<DetaljKorr>,
)

@Serializable
data class DetaljKorr(
    val beregningsIdKorr: Long,
    val stoppnivaaIdKorr: Long,
    val linjenrKorr: Int,
)

// Wrapper automatisk enkelt-Beregningsdato elementer i liste, og pakker ut en eventuell ekstra
// "beregning"-nøkkel rundt listen/objektet (sett i enkelte meldinger fra oppdragZ, se
// backend/src/test/resources/oszMeldinger og e2e/.../MottaBeregningJmsE2eTest/mottaBeregning.json).
internal object BeregningsdataListOrObjectSerializer :
    JsonTransformingSerializer<List<Beregningsdata>>(
        ListSerializer(Beregningsdata.serializer()),
    ) {
    override fun transformDeserialize(element: JsonElement): JsonElement {
        val unwrapped =
            if (element is JsonObject && element.containsKey("beregning")) {
                element.getValue("beregning")
            } else {
                element
            }
        return when (unwrapped) {
            is JsonArray -> unwrapped
            is JsonObject -> JsonArray(listOf(unwrapped))
            else -> unwrapped // lets normal error handling report invalid input types
        }
    }
}
