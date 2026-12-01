package no.nav.utbetaling.beregning.skattekort

import kotlinx.serialization.Serializable

@Serializable
data class SkattekortBestillingRequest(
    val personIdent: String,
    val aar: Int,
    val forsystem: String = "BEREGNINGSPLATTFORMEN_BEREGNINGSPLATTFORM",
)
