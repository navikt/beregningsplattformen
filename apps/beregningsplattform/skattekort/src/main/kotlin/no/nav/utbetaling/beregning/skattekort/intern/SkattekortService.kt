package no.nav.utbetaling.beregning.skattekort.intern

import java.io.IOException
import javax.sql.DataSource

import io.ktor.client.HttpClient
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import libs.auth.AzureToken
import libs.auth.AzureTokenProvider
import libs.auth.ProviderRejected
import libs.auth.ProviderUnavailable
import libs.log.appLog
import libs.log.secureLog

internal class SkattekortService(
    private val dataSource: DataSource,
    private val skattekortUrl: String,
    private val skattekortScope: String,
    private val azureTokenProvider: AzureTokenProvider,
    private val httpKlient: HttpClient,
) {
    suspend fun bestillSkattekort(request: SkattekortBestillingRequest) {
        validerPersonidentOgAar(request.personIdent, request.aar)
        val accessToken =
            when (val token = azureTokenProvider.getClientCredentialsToken(skattekortScope)) {
                is AzureToken -> token.access_token
                is ProviderRejected -> throw IllegalStateException("Entra ID avviste tokenforespørselen: HTTP ${token.status}")
                is ProviderUnavailable -> throw IllegalStateException("Entra ID er utilgjengelig")
            }

        appLog.info("Bestiller skattekort for år: ${request.aar}")
        val response =
            try {
                httpKlient.post("${skattekortUrl.trimEnd('/')}/api/v1/skattekort/bestille") {
                    bearerAuth(accessToken)
                    contentType(ContentType.Application.Json)
                    setBody(request)
                }
            } catch (feil: IOException) {
                throw SkattekortUtilgjengeligException(feil)
            }

        if (!response.status.isSuccess()) {
            appLog.warn("Bestilling av skattekort feilet med status: ${response.status.value}")
            throw IllegalStateException("Feil ved bestilling av skattekort: HTTP ${response.status.value}")
        }

        appLog.info("Bestilling av skattekort vellykket med status: ${response.status.value}")
        secureLog.info("Bestilte skattekort for ${request.personIdent} for år ${request.aar}")
    }

    fun processSkattekortBestilling(skattekortBestillingResponse: SkattekortBestillingResponse) {
        validerPersonidentOgAar(skattekortBestillingResponse.fnr, skattekortBestillingResponse.inntektsaar)
        val skattekort = skattekortBestillingResponse.toSkattekort()
        secureLog.info(
            "Mottat skattekort for ${skattekort.personident} for år ${skattekort.inntektsaar} med opplysninger: $skattekort",
        )

        secureLog.info("Mottok skattekort for ${skattekort.personident} for år ${skattekort.inntektsaar} fra ${skattekort.kilde}")
    }

    private fun validerPersonidentOgAar(
        personident: String,
        inntektsaar: Int,
    ) {
        require(personident.length == 11 && personident.all { it in '0'..'9' }) { "Personident må bestå av 11 sifre" }
        require(inntektsaar in 1900..9999) { "Ugyldig inntektsår" }
    }
}

internal class SkattekortUtilgjengeligException(
    cause: IOException,
) : IllegalStateException("Kunne ikke kontakte skattekorttjenesten", cause)
