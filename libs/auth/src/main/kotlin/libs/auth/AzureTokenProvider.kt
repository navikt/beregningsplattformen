package libs.auth

import java.net.URL

import kotlinx.serialization.json.Json

import io.ktor.http.Parameters
import io.ktor.http.ParametersBuilder
import libs.cache.TokenCache
import libs.utils.sha256

import no.nav.utbetaling.beregning.http.HttpClientFactory
import no.nav.utbetaling.beregning.log.logger

/**
 * Konfigurasjon for å hente tokens fra Entra ID og validere innkommende tokens.
 *
 * Arver forventet audience, issuer og JWKS-adresse fra [TokenConfig].
 * [tokenEndpoint] brukes til tokenforespørsler, og [clientSecret] autentiserer applikasjonen.
 * Konfigurasjonen inneholder en hemmelighet og må ikke logges.
 */
data class AzureConfig(
    val tokenEndpoint: URL,
    override val jwks: URL,
    override val issuer: String,
    override val clientId: String,
    val clientSecret: String,
) : TokenConfig(clientId, jwks, issuer)

/**
 * Henter utgående tokens fra Entra ID gjennom [TokenClient].
 *
 * Client credentials brukes når applikasjonen kaller som seg selv.
 * On-behalf-of (OBO) brukes når den kaller på vegne av brukeren i et innkommende token.
 * M2M-tokens caches per scope, mens OBO-tokens caches per scope og hash av brukertokenet.
 */
class AzureTokenProvider(
    private val json: Json,
    private val config: AzureConfig,
    private val client: TokenClient =
        TokenClient(
            http = HttpClientFactory.new(json, logger("auth")),
            name = TokenProvider.AZURE,
            cache = TokenCache(),
        ),
) {
    suspend fun getClientCredentialsToken(scope: String): TokenResponse = client.getAccessToken(config.tokenEndpoint, scope, tokenBody(scope, "client_credentials"))

    suspend fun getOnBehalfOfToken(
        access_token: String,
        scope: String,
    ): TokenResponse =
        client.getAccessToken(
            config.tokenEndpoint,
            "$scope:${access_token.sha256()}",
            tokenBody(scope, "urn:ietf:params:oauth:grant-type:jwt-bearer") {
                append("assertion", access_token)
                append("requested_token_use", "on_behalf_of")
            },
        )

    private fun tokenBody(
        scope: String,
        grantType: String,
        extra: ParametersBuilder.() -> Unit = {},
    ) = Parameters.build {
        append("client_id", config.clientId)
        append("client_secret", config.clientSecret)
        append("scope", scope)
        append("grant_type", grantType)
        extra()
    }
}
