package apps.lab.backend.dto

import java.math.BigDecimal

import kotlinx.serialization.Contextual
import kotlinx.serialization.Serializable

import libs.beregning.trekk.Faggruppe
import libs.domene.skattekort.ForskuddstrekkKode
import libs.domene.skattekort.ForskuddstrekkType

@Serializable
internal data class SkattekortDTO(
    val inntektsaar: Int,
    val forskuddstrekk: List<ForskuddstrekkRequest>,
)

@Serializable
internal data class ForskuddstrekkRequest(
    val type: ForskuddstrekkType,
    val trekkode: ForskuddstrekkKode,
    @Contextual val prosentsats: BigDecimal? = null,
    val tabellnummer: String? = null,
    val frikortbeloep: Int? = null,
    val faggruppe: Faggruppe? = null,
)
