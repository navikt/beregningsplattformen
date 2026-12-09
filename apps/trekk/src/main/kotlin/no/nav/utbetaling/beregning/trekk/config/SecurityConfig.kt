package no.nav.utbetaling.beregning.trekk.config

import java.net.URI

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

import io.ktor.client.call.body
import io.ktor.client.request.get
import io.ktor.server.application.Application
import io.ktor.server.auth.authentication
import libs.auth.TokenValidationConfig
import libs.auth.jwt
import libs.http.HttpClientFactory
import libs.kotlinx.KotlinxJson
import libs.log.appLog
import libs.log.httpLog

const val AUTHENTICATION_NAME = "azureAd"

fun Application.securityConfig(azureAdProperties: PropertiesConfig.AzureAdProperties) {
    val openIdMetadata: OpenIdMetadata = wellKnowConfig(azureAdProperties.wellKnownUrl)
    val tokenValidationConfig =
        TokenValidationConfig(
            audience = azureAdProperties.clientId,
            jwksUrl = URI(openIdMetadata.jwksUri).toURL(),
            issuer = openIdMetadata.issuer,
        )

    authentication {
        jwt(name = AUTHENTICATION_NAME, config = tokenValidationConfig, logger = appLog)
    }
}

@Serializable
data class OpenIdMetadata(
    @SerialName("jwks_uri") val jwksUri: String,
    @SerialName("issuer") val issuer: String,
    @SerialName("token_endpoint") val tokenEndpoint: String,
)

private fun wellKnowConfig(wellKnownUrl: String): OpenIdMetadata {
    val openIdMetadata: OpenIdMetadata by lazy {
        runBlocking {
            HttpClientFactory.new(KotlinxJson, logger = httpLog).use { client ->
                client.get(wellKnownUrl).body<OpenIdMetadata>()
            }
        }
    }
    return openIdMetadata
}
