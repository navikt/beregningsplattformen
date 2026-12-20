package libs.beregning.fordeler

import kotlinx.serialization.Serializable

import libs.beregning.trekk.Faggruppe
import libs.domene.skattekort.ForskuddstrekkKode
import libs.domene.skattekort.Skattekort

@Serializable
data class SkatteKontekst(
    val skattekort: Skattekort?,
    val allokeringer: Map<ForskuddstrekkKode, Faggruppe>,
)
