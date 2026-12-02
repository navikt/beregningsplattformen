package libs.beregning.fordeler

import kotlinx.serialization.Serializable

import libs.beregning.skattekort.domain.ForskuddstrekkKode
import libs.beregning.skattekort.domain.Skattekort
import libs.beregning.trekk.Faggruppe

@Serializable
data class SkatteKontekst(
    val skattekort: Skattekort?,
    val allokeringer: Map<ForskuddstrekkKode, Faggruppe>,
)
