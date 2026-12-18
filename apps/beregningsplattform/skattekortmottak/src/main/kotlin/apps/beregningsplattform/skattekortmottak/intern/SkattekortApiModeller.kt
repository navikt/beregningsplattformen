package apps.beregningsplattform.skattekortmottak.intern

import java.math.BigDecimal
import java.time.LocalDate

import kotlinx.serialization.Contextual
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonNames

@Serializable
internal data class SkattekortBestillingRequest(
    val personIdent: String,
    val aar: Int,
    val forsystem: String = "BEREGNINGSPLATTFORMEN_BEREGNINGSPLATTFORM",
)

@Serializable
internal data class SkattekortBestillingResponse(
    val id: Long? = null,
    val fnr: String,
    val inntektsaar: Int,
    val kilde: String,
    val identifikator: Int? = null,
    @Contextual
    val utstedtDato: LocalDate? = null,
    val resultatForSkattekort: String? = null,
    val forskuddstrekkList: List<ForskuddstrekkResponse> = emptyList(),
    val tilleggsopplysningList: List<String> = emptyList(),
)

@Serializable
internal data class ForskuddstrekkResponse(
    val trekkode: String,
    val frikort: FrikortResponse? = null,
    val prosentkort: ProsentkortResponse? = null,
    val trekktabell: TabellkortResponse? = null,
)

@Serializable
internal data class FrikortResponse(
    val frikortBeloep: Int?,
)

@Serializable
@OptIn(ExperimentalSerializationApi::class)
internal data class ProsentkortResponse(
    @Contextual
    val prosentSats: BigDecimal,
    @Contextual
    @JsonNames("antallMndForTrekk")
    val antallMaanederForTrekk: BigDecimal? = null,
)

@Serializable
@OptIn(ExperimentalSerializationApi::class)
internal data class TabellkortResponse(
    @JsonNames("tabell")
    val tabellnummer: String,
    @Contextual
    val prosentSats: BigDecimal,
    @Contextual
    @JsonNames("antallMndForTrekk")
    val antallMaanederForTrekk: BigDecimal,
)
