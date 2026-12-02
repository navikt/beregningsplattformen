package libs.beregning.fordeler

import kotlinx.serialization.Serializable

import domene.skattekort.ForskuddstrekkKode
import domene.skattekort.Skattekort
import libs.beregning.trekk.Faggruppe

@Serializable
data class SkatteKontekst(
    val skattekort: Skattekort?,
    val allokeringer: Map<ForskuddstrekkKode, Faggruppe>,
)
