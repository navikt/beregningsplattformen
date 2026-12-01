package libs.auth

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
import libs.cache.Cache
import libs.cache.CacheKey
import libs.cache.TokenCache

import no.nav.utbetaling.beregning.log.Log
import no.nav.utbetaling.beregning.log.logger

private val authLog = logger("auth")

/** Samler leverandørnavn som brukes i tokenklienten og Ktors autentiseringsoppsett. */
object TokenProvider {
    const val AZURE = "AzureAD"
}

/**
 * Sender tokenforespørsler som skjemadata over HTTP og gjenbruker tokens fra en [Cache].
 *
 * [AzureTokenProvider] bestemmer skjemaet og cachenøkkelen. Klienten returnerer [TokenResponse]
 * og cacher bare vellykkede [AzureToken]-responser. Den verifiserer ikke JWT-signaturer.
 */
class TokenClient(
    private val http: HttpClient,
    private val name: String,
    private val cache: Cache<AzureToken> = TokenCache(),
) {
    suspend fun getAccessToken(
        tokenUrl: URL,
        key: CacheKey,
        body: Parameters,
    ): TokenResponse =
        when (val token = cache.get(key)) {
            null -> update(tokenUrl, key, body)
            else -> token
        }

    private suspend fun update(
        tokenUrl: URL,
        key: CacheKey,
        body: Parameters,
    ): TokenResponse =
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
            Log.warn("Failed to get token from provider: $name (${cause::class.simpleName})")
            ProviderUnavailable()
        }

    private suspend fun HttpResponse.into(): TokenResponse =
        when (status.value) {
            in 200..299 -> body<AzureToken>()
            HttpStatusCode.TooManyRequests.value -> ProviderUnavailable(status.value)
            in 400..499 -> ProviderRejected(status.value)
            else -> {
                authLog.warn("Failed to get token from provider: $name, HTTP ${status.value}")
                ProviderUnavailable(status.value)
            }
        }
}
