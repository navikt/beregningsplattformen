package no.nav.utbetaling.beregning.lab.beregning

import java.math.BigDecimal

import kotlinx.serialization.Contextual
import kotlinx.serialization.Serializable

import domene.skattekort.ForskuddstrekkKode
import domene.skattekort.ForskuddstrekkType
import libs.beregning.trekk.Faggruppe

@Serializable
data class SkattekortDTO(
    val inntektsaar: Int,
    val forskuddstrekk: List<ForskuddstrekkRequest>,
)

@Serializable
data class ForskuddstrekkRequest(
    val type: ForskuddstrekkType,
    val trekkode: ForskuddstrekkKode,
    @Contextual val prosentsats: BigDecimal? = null,
    val tabellnummer: String? = null,
    val frikortbeloep: Int? = null,
    val faggruppe: Faggruppe? = null,
)
