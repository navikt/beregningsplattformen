package no.nav.utbetaling.beregning.lab.security

import java.net.URI
import java.time.Instant
import java.util.Base64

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
import libs.auth.TokenValidationConfig

import no.nav.security.mock.oauth2.withMockOAuth2Server
import no.nav.utbetaling.beregning.lab.config.ApplicationState
import no.nav.utbetaling.beregning.lab.config.commonConfig
import no.nav.utbetaling.beregning.lab.config.routingConfig

internal class AutentiseringIntegrasjonTest :
    FunSpec({
        fun setupTestApplication(
            config: TokenValidationConfig,
            testblock: suspend ApplicationTestBuilder.() -> Unit,
        ) = testApplication {
            application {
                commonConfig(config)
                routingConfig(ApplicationState())
            }
            testblock()
        }

        test("gyldig token slipper gjennom autentisering på beregningsendepunktet") {
            withMockOAuth2Server {
                val config =
                    TokenValidationConfig(
                        jwksUrl = URI(jwksUrl("default").toString()).toURL(),
                        issuer = issuerUrl("default").toString(),
                        audience = "lab-test",
                    )
                val token = issueToken(issuerId = "default", audience = config.audience).serialize()

                setupTestApplication(config) {
                    val respons =
                        client.post("/api/v1/beregn") {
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
                val config =
                    TokenValidationConfig(
                        jwksUrl = URI(jwksUrl("default").toString()).toURL(),
                        issuer = issuerUrl("default").toString(),
                        audience = "lab-test",
                    )
                val tokenMedFeilAudience = issueToken(issuerId = "default", audience = "annen-tjeneste").serialize()

                setupTestApplication(config) {
                    listOf("ugyldig-token", tokenMedFeilAudience).forEach { token ->
                        val respons =
                            client.post("/api/v1/beregn") {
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
                val config =
                    TokenValidationConfig(
                        jwksUrl = URI(jwksUrl("default").toString()).toURL(),
                        issuer = issuerUrl("default").toString(),
                        audience = "lab-test",
                    )
                val utstedtTidspunkt = Instant.now().minusSeconds(7200).epochSecond
                val token =
                    issueToken(
                        issuerId = "default",
                        audience = config.audience,
                        claims = mapOf("iat" to utstedtTidspunkt, "nbf" to utstedtTidspunkt),
                        expiry = -3600,
                    ).serialize()

                setupTestApplication(config) {
                    val respons =
                        client.post("/api/v1/beregn") {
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
                val config =
                    TokenValidationConfig(
                        jwksUrl = URI(jwksUrl("default").toString()).toURL(),
                        issuer = issuerUrl("default").toString(),
                        audience = "lab-test",
                    )
                val token =
                    issueToken(
                        issuerId = "default",
                        audience = config.audience,
                        claims = mapOf("iss" to issuerUrl("annen-utsteder").toString()),
                    ).serialize()

                setupTestApplication(config) {
                    val respons =
                        client.post("/api/v1/beregn") {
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
                val config =
                    TokenValidationConfig(
                        jwksUrl = URI(jwksUrl("default").toString()).toURL(),
                        issuer = issuerUrl("default").toString(),
                        audience = "lab-test",
                    )
                val deler = issueToken(issuerId = "default", audience = config.audience).serialize().split('.')
                val signatur = Base64.getUrlDecoder().decode(deler[2])
                signatur[0] = (signatur[0].toInt() xor 1).toByte()
                val ugyldigSignatur = Base64.getUrlEncoder().withoutPadding().encodeToString(signatur)
                val token = "${deler[0]}.${deler[1]}.$ugyldigSignatur"

                setupTestApplication(config) {
                    val respons =
                        client.post("/api/v1/beregn") {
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
                val config =
                    TokenValidationConfig(
                        jwksUrl = URI(jwksUrl("default").toString()).toURL(),
                        issuer = issuerUrl("default").toString(),
                        audience = "lab-test",
                    )

                setupTestApplication(config) {
                    val respons =
                        client.post("/api/v1/beregn") {
                            contentType(ContentType.Application.Json)
                            setBody("{}")
                        }

                    respons.status shouldBe HttpStatusCode.Unauthorized
                }
            }
        }
    })
