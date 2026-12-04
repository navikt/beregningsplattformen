package libs.auth

import java.time.Instant

import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient

import libs.cache.Token

private const val LEEWAY_SEC = 60

/**
 * Resultatet av å hente et utgående token med [TokenClient].
 *
 * Kalleren må håndtere enten et [AzureToken], en avvist forespørsel eller en utilgjengelig leverandør.
 */
sealed interface TokenResponse

/**
 * Tokenleverandøren avviste forespørselen med en 4xx-status, bortsett fra 429.
 *
 * [status] er HTTP-statusen fra leverandøren, ikke et svar fra API-et applikasjonen skal kalle.
 */
data class ProviderRejected(
    val status: Int,
) : TokenResponse

/**
 * Token kunne ikke hentes, for eksempel på grunn av nettverksfeil, HTTP 429 eller en serverfeil.
 *
 * [status] inneholder leverandørens HTTP-status når klienten har klassifisert en HTTP-feil.
 * Ved unntak returneres resultatet uten status.
 */
data class ProviderUnavailable(
    val status: Int? = null,
) : TokenResponse

/**
 * Tokenresponsen fra Entra ID, med selve tokenet og levetiden i sekunder.
 *
 * Implementerer [Token] og regner tokenet som utløpt 60 sekunder før levetiden er ute,
 * slik at [TokenClient] kan hente et nytt token ved neste oppslag.
 * Klassen verifiserer ikke JWT-innholdet. Den inneholder en hemmelighet og må ikke logges.
 */
@Serializable
data class AzureToken(
    val expires_in: Long,
    val access_token: String,
) : Token,
    TokenResponse {
    @Transient
    private val expiry: Instant = Instant.now().plusSeconds(expires_in - LEEWAY_SEC)

    override fun isExpired(): Boolean = Instant.now().isAfter(expiry)

    override fun toString(): String =
        """
        Expiry: $expires_in 
        Token:  $access_token
        """.trimIndent()
}
