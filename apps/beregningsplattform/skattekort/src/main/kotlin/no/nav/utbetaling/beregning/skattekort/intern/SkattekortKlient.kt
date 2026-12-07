package no.nav.utbetaling.beregning.skattekort.intern

import java.io.IOException

import io.ktor.client.HttpClient
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import libs.log.appLog
import libs.log.secureLog
import libs.tokenclient.AzureToken
import libs.tokenclient.AzureTokenClient
import libs.tokenclient.TokenProviderUnavailable
import libs.tokenclient.TokenRequestRejected

internal class SkattekortKlient(
    private val skattekortUrl: String,
    private val skattekortScope: String,
    private val azureTokenClient: AzureTokenClient,
    private val httpKlient: HttpClient,
) {
    suspend fun bestillSkattekort(request: SkattekortBestillingRequest) {
        val accessToken =
            when (val token = azureTokenClient.getClientCredentialsToken(skattekortScope)) {
                is AzureToken -> token.access_token
                is TokenRequestRejected -> throw IllegalStateException("Entra ID avviste tokenforespørselen: HTTP ${token.status}")
                is TokenProviderUnavailable -> throw IllegalStateException("Entra ID er utilgjengelig")
            }

        val respons =
            try {
                httpKlient.post("$skattekortUrl/api/v1/skattekort/bestille") {
                    bearerAuth(accessToken)
                    contentType(ContentType.Application.Json)
                    setBody(request)
                }
            } catch (feil: IOException) {
                throw SkattekortUtilgjengeligException(feil)
            }

        if (!respons.status.isSuccess()) {
            appLog.warn("Bestilling av skattekort feilet med status: ${respons.status.value}")
            throw IllegalStateException("Feil ved bestilling av skattekort: HTTP ${respons.status.value}")
        }

        appLog.info("Bestilling av skattekort vellykket med status: ${respons.status.value}")
        secureLog.info("Bestilte skattekort for ${request.personIdent} for år ${request.aar}")
    }
}

internal class SkattekortUtilgjengeligException(
    cause: IOException,
) : IllegalStateException("Kunne ikke kontakte skattekorttjenesten", cause)
