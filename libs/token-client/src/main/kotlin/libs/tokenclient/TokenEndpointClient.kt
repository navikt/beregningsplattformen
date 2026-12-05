package libs.tokenclient

import java.net.URL

import kotlinx.coroutines.CancellationException

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.accept
import io.ktor.client.request.forms.FormDataContent
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.Parameters
import io.ktor.http.contentType
import libs.tokenclient.cache.Cache
import libs.tokenclient.cache.CacheKey
import libs.tokenclient.cache.TokenCache
import org.slf4j.Logger

/**
 * Sender tokenforespørsler som skjemadata over HTTP og gjenbruker tokens fra en [Cache].
 *
 * [AzureTokenClient] bestemmer skjemaet og cachenøkkelen. Klienten returnerer [TokenResult]
 * og cacher bare vellykkede [AzureToken]-responser. Den verifiserer ikke JWT-signaturer.
 */
internal class TokenEndpointClient(
    private val http: HttpClient,
    private val name: String,
    private val logger: Logger,
    private val cache: Cache<AzureToken> = TokenCache(),
) {
    suspend fun getAccessToken(
        tokenUrl: URL,
        key: CacheKey,
        body: Parameters,
    ): TokenResult =
        when (val token = cache.get(key)) {
            null -> update(tokenUrl, key, body)
            else -> token
        }

    private suspend fun update(
        tokenUrl: URL,
        key: CacheKey,
        body: Parameters,
    ): TokenResult =
        try {
            val res =
                http.post(tokenUrl) {
                    accept(ContentType.Application.Json)
                    contentType(ContentType.Application.FormUrlEncoded)
                    setBody(FormDataContent(body))
                }

            val token = res.into()
            if (token is AzureToken) cache.add(key, token)
            token
        } catch (cause: CancellationException) {
            throw cause
        } catch (cause: Exception) {
            logger.warn("Failed to get token from provider: $name (${cause::class.simpleName})")
            TokenProviderUnavailable()
        }

    private suspend fun HttpResponse.into(): TokenResult =
        when (status.value) {
            in 200..299 -> body<AzureToken>()
            HttpStatusCode.TooManyRequests.value -> TokenProviderUnavailable(status.value)
            in 400..499 -> TokenRequestRejected(status.value)
            else -> {
                logger.warn("Failed to get token from provider: $name, HTTP ${status.value}")
                TokenProviderUnavailable(status.value)
            }
        }
}
