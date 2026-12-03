package no.nav.utbetaling.beregning.beregningsmottak

import kotlinx.serialization.Serializable

@Serializable
internal data class LockResponse(
    val lockId: Long? = null,
    val status: LockStatusCode? = null,
)

@Serializable
internal enum class LockStatusCode {
    OK,
    ALLEREDE_LAAST,
    MANGLER_LAAS,
    IKKE_LAAST_OPP,
    UGYLDIG_FORMAT,
    UKJENT_FEIL,
}
