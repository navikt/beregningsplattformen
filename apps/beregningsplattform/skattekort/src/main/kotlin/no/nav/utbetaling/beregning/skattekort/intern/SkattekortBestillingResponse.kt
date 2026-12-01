package no.nav.utbetaling.beregning.skattekort.intern

import kotlinx.serialization.Serializable

import no.nav.utbetaling.beregning.kotlinx.BigDecimalJson
import no.nav.utbetaling.beregning.kotlinx.LocalDateJson

@Serializable
internal data class SkattekortBestillingResponse(
    val fnr: String,
    val inntektsaar: Int,
    val kilde: String,
    val identifikator: Int?,
    val utstedtDato: LocalDateJson?,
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
    val prosentSats: BigDecimalJson,
    val antallMaanederForTrekk: BigDecimalJson? = null,
)

@Serializable
internal data class TabellkortResponse(
    val tabellnummer: String,
    val prosentSats: BigDecimalJson,
    val antallMaanederForTrekk: BigDecimalJson,
)
