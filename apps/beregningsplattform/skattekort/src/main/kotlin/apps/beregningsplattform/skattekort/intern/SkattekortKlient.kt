package apps.beregningsplattform.skattekort.intern

import java.io.IOException
import java.nio.channels.UnresolvedAddressException
import java.security.cert.CertificateException

import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.withTimeoutOrNull

import io.ktor.client.HttpClient
import io.ktor.client.plugins.expectSuccess
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.post
import io.ktor.client.request.preparePost
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.cio.ParserException
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import libs.log.open
import libs.log.sensitive
import libs.tokenclient.AzureToken
import libs.tokenclient.AzureTokenClient
import libs.tokenclient.AzureTokenClientConfig
import libs.tokenclient.TokenProviderUnavailable
import libs.tokenclient.TokenRequestRejected
import org.slf4j.helpers.NOPLogger

internal class SkattekortKlient(
    private val skattekortUrl: String,
    private val skattekortScope: String,
    private val azureTokenClient: AzureTokenClient,
    private val httpKlient: HttpClient,
) {
    private val bestillingsUrl = "$skattekortUrl/api/v1/skattekort/bestille"

    suspend fun bestillSkattekort(request: SkattekortBestillingRequest) {
        val accessToken =
            when (val token = azureTokenClient.getClientCredentialsToken(skattekortScope)) {
                is AzureToken -> token.access_token
                is TokenRequestRejected -> throw IllegalStateException("Entra ID avviste tokenforespørselen: HTTP ${token.status}")
                is TokenProviderUnavailable -> throw IllegalStateException("Entra ID er utilgjengelig")
            }

        val respons =
            try {
                httpKlient.post(bestillingsUrl) {
                    bestillingsdata(accessToken, request)
                }
            } catch (feil: IOException) {
                throw SkattekortUtilgjengeligException(feil)
            }

        if (!respons.status.isSuccess()) {
            open.warn("Bestilling av skattekort feilet med status: ${respons.status.value}")
            throw IllegalStateException("Feil ved bestilling av skattekort: HTTP ${respons.status.value}")
        }

        open.info("Bestilling av skattekort vellykket med status: ${respons.status.value}")
        sensitive.info("Bestilte skattekort for ${request.personIdent} for år ${request.aar}")
    }

    suspend fun sendUtenLogging(request: SkattekortBestillingRequest): SkattekortSenderesultat =
        withTimeoutOrNull(30.seconds) {
            val token =
                azureTokenClient.getClientCredentialsToken(skattekortScope) as? AzureToken
                    ?: return@withTimeoutOrNull SkattekortSenderesultat.TOKENFEIL

            try {
                httpKlient
                    .preparePost(bestillingsUrl) {
                        expectSuccess = false
                        bestillingsdata(token.access_token, request)
                    }.execute { respons ->
                        when (respons.status.value) {
                            in 200..299 -> SkattekortSenderesultat.SENDT
                            401, 403 -> SkattekortSenderesultat.HTTP_TILGANGSFEIL
                            429 -> SkattekortSenderesultat.HTTP_BEGRENSNING
                            in 500..599 -> SkattekortSenderesultat.HTTP_SERVERFEIL
                            else -> SkattekortSenderesultat.HTTP_AVVIST
                        }
                    }
            } catch (_: IOException) {
                SkattekortSenderesultat.TRANSPORTFEIL
            } catch (_: UnresolvedAddressException) {
                SkattekortSenderesultat.TRANSPORTFEIL
            } catch (_: CertificateException) {
                SkattekortSenderesultat.TRANSPORTFEIL
            } catch (_: ParserException) {
                SkattekortSenderesultat.TRANSPORTFEIL
            } catch (feil: NumberFormatException) {
                if (!feil.erCioStatuskodefeil()) throw feil
                SkattekortSenderesultat.TRANSPORTFEIL
            } catch (feil: IllegalStateException) {
                if (!feil.erCioSvarhodeForLangt()) throw feil
                SkattekortSenderesultat.TRANSPORTFEIL
            }
        } ?: SkattekortSenderesultat.TIDSAVBRUDD

    private fun HttpRequestBuilder.bestillingsdata(
        accessToken: String,
        request: SkattekortBestillingRequest,
    ) {
        bearerAuth(accessToken)
        contentType(ContentType.Application.Json)
        setBody(request)
    }

    companion object {
        /**
         * Bruk en HTTP-klient uten logging og automatiske omdirigeringer.
         * Tokenklienten deler den, men logger ikke tokenutfall som den ordinære Entra-klienten gjør.
         */
        fun forUtsending(
            skattekortUrl: String,
            skattekortScope: String,
            azureTokenClientConfig: AzureTokenClientConfig,
            httpKlient: HttpClient,
        ): SkattekortKlient =
            SkattekortKlient(
                skattekortUrl,
                skattekortScope,
                AzureTokenClient(azureTokenClientConfig, httpKlient, NOPLogger.NOP_LOGGER),
                httpKlient,
            )
    }
}

// Ktor CIO 3.6.2 bruker error(), ikke ParserException, når svarhodet treffer linjegrensen.
private fun IllegalStateException.erCioSvarhodeForLangt(): Boolean =
    javaClass == IllegalStateException::class.java &&
        message == "Header line length limit exceeded" &&
        stackTrace.firstOrNull()?.let { it.className == "io.ktor.http.cio.HttpParserKt" && it.methodName == "parseHeaders" } == true

// Ktor CIO 3.6.2 bruker NumberFormatException for ugyldige tegn i statuskoden.
private fun NumberFormatException.erCioStatuskodefeil(): Boolean {
    // Coroutine stack-trace recovery can attach the original exception as the cause.
    val original = (cause as? NumberFormatException)?.takeIf { it.message == message } ?: this
    return original.stackTrace.firstOrNull()?.let {
        it.className == "io.ktor.http.cio.HttpParserKt" && it.methodName == "parseStatusCode"
    } == true
}

internal enum class SkattekortSenderesultat(
    val avhengighetsfeil: Boolean,
) {
    SENDT(false),
    TOKENFEIL(true),
    TRANSPORTFEIL(true),
    TIDSAVBRUDD(true),
    HTTP_TILGANGSFEIL(true),
    HTTP_BEGRENSNING(true),
    HTTP_SERVERFEIL(true),
    HTTP_AVVIST(false),
}

internal class SkattekortUtilgjengeligException(
    cause: IOException,
) : IllegalStateException("Kunne ikke kontakte skattekorttjenesten", cause)
