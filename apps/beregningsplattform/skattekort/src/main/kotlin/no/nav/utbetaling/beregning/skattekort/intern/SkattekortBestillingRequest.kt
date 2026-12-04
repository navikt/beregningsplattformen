package no.nav.utbetaling.beregning.skattekort.intern

import kotlinx.serialization.Serializable

@Serializable
internal data class SkattekortBestillingRequest(
    val personIdent: String,
    val aar: Int,
    val forsystem: String = "BEREGNINGSPLATTFORMEN_BEREGNINGSPLATTFORM",
)
