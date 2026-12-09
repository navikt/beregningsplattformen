package no.nav.utbetaling.beregning.skattekort.intern

import java.math.BigDecimal
import java.time.LocalDate

import kotlinx.serialization.Contextual
import kotlinx.serialization.Serializable

@Serializable
internal data class SkattekortBestillingRequest(
    val personIdent: String,
    val aar: Int,
    val forsystem: String = "BEREGNINGSPLATTFORMEN_BEREGNINGSPLATTFORM",
)

@Serializable
internal data class SkattekortBestillingResponse(
    val fnr: String,
    val inntektsaar: Int,
    val kilde: String,
    val identifikator: Int?,
    @Contextual
    val utstedtDato: LocalDate?,
    val resultatForSkattekort: String?,
    val forskuddstrekkList: List<ForskuddstrekkResponse>,
    val tillegsopplysningList: List<String> = emptyList(),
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
internal data class ProsentkortResponse(
    @Contextual
    val prosentSats: BigDecimal,
    @Contextual
    val antallMaanederForTrekk: BigDecimal? = null,
)

@Serializable
internal data class TabellkortResponse(
    val tabellnummer: String,
    @Contextual
    val prosentSats: BigDecimal,
    @Contextual
    val antallMaanederForTrekk: BigDecimal,
)
