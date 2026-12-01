package no.nav.utbetaling.beregning.skattekort

import java.math.BigDecimal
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

import no.nav.utbetaling.beregning.log.appLog
import no.nav.utbetaling.beregning.log.secureLog

class SkattekortService(
    private val dataSource: DataSource,
    config: Map<String, String> = System.getenv(),
    private val azureTokenProvider: AzureTokenProvider,
    private val httpKlient: HttpClient,
) {
    private fun Map<String, String>.configFor(key: String): String = requireNotNull(this[key]) { "Mangler config for $key" }

    private val skattekortUrl = config.configFor("SKATTEKORT_API_URL")
    private val skattekortScope = config.configFor("SKATTEKORT_API_SCOPE")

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
            httpKlient.post("${skattekortUrl.trimEnd('/')}/api/v1/skattekort/bestille") {
                bearerAuth(accessToken)
                contentType(ContentType.Application.Json)
                setBody(request)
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
        val skattekort = mapSkattekortResponseToSkattekort(skattekortBestillingResponse)
        secureLog.info(
            "Mottat skattekort for ${skattekort.personident} for år ${skattekort.inntektsaar} med opplysninger: $skattekort",
        )

        secureLog.info("Mottok skattekort for ${skattekort.personident} for år ${skattekort.inntektsaar} fra ${skattekort.kilde}")
    }

    private fun mapSkattekortResponseToSkattekort(response: SkattekortBestillingResponse): Skattekort =
        Skattekort(
            personident = response.fnr,
            inntektsaar = response.inntektsaar,
            kilde = response.kilde,
            identifikator = response.identifikator,
            utstedtDato = response.utstedtDato,
            tilleggsopplysning = response.tillegsopplysningList.map { Tilleggsopplysning.fromValue(it) }.toSet(),
            forskuddsTrekk =
                response.forskuddstrekkList.map { trekk ->
                    val type = getForskuddstrekkType(trekk)
                    val tabell = trekk.trekktabell
                    val prosent = trekk.prosentkort
                    val frikort = trekk.frikort
                    val prosentsats = tabell?.prosentSats ?: prosent?.prosentSats
                    val maaneder = tabell?.antallMaanederForTrekk ?: prosent?.antallMaanederForTrekk
                    require(tabell == null || tabell.tabellnummer.isNotBlank()) { "Tabellnummer mangler" }
                    require(prosentsats == null || (prosentsats in BigDecimal.ZERO..BigDecimal("100") && prosentsats.stripTrailingZeros().scale() <= 2)) {
                        "Ugyldig prosentsats"
                    }
                    require(maaneder == null || (maaneder > BigDecimal.ZERO && maaneder <= BigDecimal("12") && maaneder.stripTrailingZeros().scale() <= 1)) {
                        "Ugyldig antall trekkmåneder"
                    }
                    require(frikort?.frikortBeloep == null || frikort.frikortBeloep >= 0) { "Ugyldig frikortbeløp" }
                    Forskuddstrekk(
                        trekkKode = ForskuddstrekkKode.fromValue(trekk.trekkode),
                        typeForskuddsTrekk = type,
                        trekktabell = tabell?.tabellnummer,
                        prosentsats = prosentsats,
                        antallMndForTrekk = maaneder,
                        frikortBelop = frikort?.frikortBeloep,
                    )
                },
        )

    private fun getForskuddstrekkType(response: ForskuddstrekkResponse): ForskuddstrekkType {
        require(listOf(response.frikort, response.trekktabell, response.prosentkort).count { it != null } == 1) {
            "Forskuddstrekk må ha nøyaktig én trekktype"
        }
        return when {
            response.frikort != null -> ForskuddstrekkType.FRIKORT
            response.trekktabell != null -> ForskuddstrekkType.TABELLKORT
            response.prosentkort != null -> ForskuddstrekkType.PROSENTKORT
            else -> throw IllegalArgumentException("Trekktypen mangler")
        }
    }

    private fun validerPersonidentOgAar(
        personident: String,
        inntektsaar: Int,
    ) {
        require(personident.length == 11 && personident.all { it in '0'..'9' }) { "Personident må bestå av 11 sifre" }
        require(inntektsaar in 1900..9999) { "Ugyldig inntektsår" }
    }
}
