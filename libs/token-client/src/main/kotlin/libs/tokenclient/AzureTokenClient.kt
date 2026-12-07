package libs.tokenclient

import java.net.URL

import io.ktor.client.HttpClient
import io.ktor.http.Parameters
import io.ktor.http.ParametersBuilder
import libs.tokenclient.cache.TokenCache
import org.slf4j.Logger

/**
 * Konfigurasjon for å hente tokens fra Entra ID.
 *
 * [tokenEndpoint] brukes til tokenforespørsler, og [clientSecret] autentiserer applikasjonen.
 * Konfigurasjonen inneholder en hemmelighet og må ikke logges.
 */
data class AzureTokenClientConfig(
    val tokenEndpoint: URL,
    val clientId: String,
    val clientSecret: String,
)

/**
 * Henter utgående tokens fra Entra ID gjennom [TokenEndpointClient].
 *
 * Client credentials brukes når applikasjonen kaller som seg selv.
 * On-behalf-of (OBO) brukes når den kaller på vegne av brukeren i et innkommende token.
 * M2M-tokens caches per scope, mens OBO-tokens caches per scope og hash av brukertokenet.
 */
class AzureTokenClient(
    private val config: AzureTokenClientConfig,
    httpClient: HttpClient,
    logger: Logger,
) {
    private val client =
        TokenEndpointClient(
            http = httpClient,
            name = "AzureAD",
            logger = logger,
            cache = TokenCache(),
        )

    suspend fun getClientCredentialsToken(scope: String): TokenResult = client.getAccessToken(config.tokenEndpoint, scope, tokenBody(scope, "client_credentials"))

    suspend fun getOnBehalfOfToken(
        access_token: String,
        scope: String,
    ): TokenResult =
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
