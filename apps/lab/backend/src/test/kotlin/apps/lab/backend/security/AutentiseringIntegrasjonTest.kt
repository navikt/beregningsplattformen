package apps.lab.backend.security

import java.net.URI
import java.time.Instant
import java.util.Base64

import apps.lab.backend.api.API_V1
import apps.lab.backend.config.ApplicationState
import apps.lab.backend.config.installAzureAuthentication
import apps.lab.backend.config.installContentNegotiation
import apps.lab.backend.config.installProblemDetails
import apps.lab.backend.config.routingConfig
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import libs.authentication.TokenValidationConfig

import no.nav.security.mock.oauth2.MockOAuth2Server
import no.nav.security.mock.oauth2.withMockOAuth2Server

internal class AutentiseringIntegrasjonTest :
    FunSpec({
        fun setupTestApplication(
            config: TokenValidationConfig,
            testblock: suspend ApplicationTestBuilder.() -> Unit,
        ) = testApplication {
            application {
                installAzureAuthentication(config)
                installContentNegotiation()
                installProblemDetails()
                routingConfig(ApplicationState())
            }
            testblock()
        }

        test("gyldig token slipper gjennom autentisering på beregningsendepunktet") {
            withMockOAuth2Server {
                val token = gyldigToken()

                setupTestApplication(tokenValidationConfig()) {
                    val respons =
                        client.post("$API_V1/beregn") {
                            bearerAuth(token)
                            contentType(ContentType.Application.Json)
                            setBody("{}")
                        }

                    respons.status shouldBe HttpStatusCode.BadRequest
                }
            }
        }

        test("ugyldig token gir 401 på beregningsendepunktet") {
            withMockOAuth2Server {
                val tokenMedFeilAudience = gyldigToken(audience = "annen-tjeneste")

                setupTestApplication(tokenValidationConfig()) {
                    listOf("ugyldig-token", tokenMedFeilAudience).forEach { token ->
                        val respons =
                            client.post("$API_V1/beregn") {
                                bearerAuth(token)
                                contentType(ContentType.Application.Json)
                                setBody("{}")
                            }

                        respons.status shouldBe HttpStatusCode.Unauthorized
                    }
                }
            }
        }

        test("utløpt token gir 401 på beregningsendepunktet") {
            withMockOAuth2Server {
                val token = utløptToken()

                setupTestApplication(tokenValidationConfig()) {
                    val respons =
                        client.post("$API_V1/beregn") {
                            bearerAuth(token)
                            contentType(ContentType.Application.Json)
                            setBody("{}")
                        }

                    respons.status shouldBe HttpStatusCode.Unauthorized
                }
            }
        }

        test("token med feil issuer gir 401 på beregningsendepunktet") {
            withMockOAuth2Server {
                val token = tokenMedFeilIssuer()

                setupTestApplication(tokenValidationConfig()) {
                    val respons =
                        client.post("$API_V1/beregn") {
                            bearerAuth(token)
                            contentType(ContentType.Application.Json)
                            setBody("{}")
                        }

                    respons.status shouldBe HttpStatusCode.Unauthorized
                }
            }
        }

        test("token med ugyldig signatur gir 401 på beregningsendepunktet") {
            withMockOAuth2Server {
                val token = tokenMedUgyldigSignatur()

                setupTestApplication(tokenValidationConfig()) {
                    val respons =
                        client.post("$API_V1/beregn") {
                            bearerAuth(token)
                            contentType(ContentType.Application.Json)
                            setBody("{}")
                        }

                    respons.status shouldBe HttpStatusCode.Unauthorized
                }
            }
        }

        test("manglende token gir 401 på beregningsendepunktet") {
            withMockOAuth2Server {
                setupTestApplication(tokenValidationConfig()) {
                    val respons =
                        client.post("$API_V1/beregn") {
                            contentType(ContentType.Application.Json)
                            setBody("{}")
                        }

                    respons.status shouldBe HttpStatusCode.Unauthorized
                }
            }
        }
    })

private const val AUDIENCE = "lab-test"

private fun MockOAuth2Server.gyldigToken(audience: String = AUDIENCE): String = issueToken(issuerId = "default", audience = audience).serialize()

private fun MockOAuth2Server.utløptToken(): String {
    val utstedtTidspunkt = Instant.now().minusSeconds(7200).epochSecond
    return issueToken(
        issuerId = "default",
        audience = AUDIENCE,
        claims = mapOf("iat" to utstedtTidspunkt, "nbf" to utstedtTidspunkt),
        expiry = -3600,
    ).serialize()
}

private fun MockOAuth2Server.tokenMedFeilIssuer(): String =
    issueToken(
        issuerId = "default",
        audience = AUDIENCE,
        claims = mapOf("iss" to issuerUrl("annen-utsteder").toString()),
    ).serialize()

private fun MockOAuth2Server.tokenMedUgyldigSignatur(): String {
    val (header, payload, kodetSignatur) = gyldigToken().split('.')
    val signatur = Base64.getUrlDecoder().decode(kodetSignatur)
    signatur[0] = (signatur[0].toInt() xor 1).toByte()
    return "$header.$payload.${Base64.getUrlEncoder().withoutPadding().encodeToString(signatur)}"
}

private fun MockOAuth2Server.tokenValidationConfig(): TokenValidationConfig =
    TokenValidationConfig(
        jwksUrl = URI(jwksUrl("default").toString()).toURL(),
        issuer = issuerUrl("default").toString(),
        audience = AUDIENCE,
    )
