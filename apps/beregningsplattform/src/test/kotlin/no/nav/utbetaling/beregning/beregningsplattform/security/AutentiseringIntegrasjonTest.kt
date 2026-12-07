package no.nav.utbetaling.beregning.beregningsplattform.security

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
import io.ktor.server.auth.authenticate
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import io.mockk.mockk
import libs.auth.AuthenticationProviderNames
import libs.auth.TokenValidationConfig

import no.nav.security.mock.oauth2.withMockOAuth2Server
import no.nav.utbetaling.beregning.beregningsplattform.config.installAzureAuthentication
import no.nav.utbetaling.beregning.beregningsplattform.config.installContentNegotiation
import no.nav.utbetaling.beregning.skattekort.Skattekort
import no.nav.utbetaling.beregning.skattekort.skattekortApi

internal class AutentiseringIntegrasjonTest :
    FunSpec({
        val skattekort = mockk<Skattekort>(relaxed = true)

        fun setupTestApplication(
            config: TokenValidationConfig,
            testblock: suspend ApplicationTestBuilder.() -> Unit,
        ) = testApplication {
            application {
                installContentNegotiation()
                installAzureAuthentication(config)
            }
            routing {
                authenticate(AuthenticationProviderNames.AZURE) {
                    skattekortApi(skattekort)
                }
            }
            testblock()
        }

        test("gyldig token slipper gjennom autentisering på begge skattekortendepunktene") {
            withMockOAuth2Server {
                val config =
                    TokenValidationConfig(
                        jwksUrl = URI(jwksUrl("default").toString()).toURL(),
                        issuer = issuerUrl("default").toString(),
                        audience = "skattekort-test",
                    )
                val token = issueToken(issuerId = "default", audience = config.audience).serialize()

                setupTestApplication(config) {
                    val bestilling =
                        client.post("/api/v1/skattekort/bestill-skattekort") {
                            bearerAuth(token)
                            contentType(ContentType.Application.Json)
                            setBody("{}")
                        }

                    bestilling.status shouldBe HttpStatusCode.BadRequest

                    val mottak =
                        client.post("/api/v1/skattekort/motta-skattekort-bestilling") {
                            bearerAuth(token)
                            contentType(ContentType.Application.Json)
                            setBody("{}")
                        }

                    mottak.status shouldBe HttpStatusCode.BadRequest
                }
            }
        }

        test("ugyldig token gir 401 på begge skattekortendepunktene") {
            withMockOAuth2Server {
                val config =
                    TokenValidationConfig(
                        jwksUrl = URI(jwksUrl("default").toString()).toURL(),
                        issuer = issuerUrl("default").toString(),
                        audience = "skattekort-test",
                    )
                val tokenMedFeilAudience = issueToken(issuerId = "default", audience = "annen-tjeneste").serialize()

                setupTestApplication(config) {
                    listOf("ugyldig-token", tokenMedFeilAudience).forEach { token ->
                        listOf(
                            "bestill-skattekort",
                            "motta-skattekort-bestilling",
                        ).forEach { endepunkt ->
                            val respons =
                                client.post("/api/v1/skattekort/$endepunkt") {
                                    bearerAuth(token)
                                    contentType(ContentType.Application.Json)
                                    setBody("{}")
                                }

                            respons.status shouldBe HttpStatusCode.Unauthorized
                        }
                    }
                }
            }
        }

        test("utløpt token gir 401 på begge skattekortendepunktene") {
            withMockOAuth2Server {
                val config =
                    TokenValidationConfig(
                        jwksUrl = URI(jwksUrl("default").toString()).toURL(),
                        issuer = issuerUrl("default").toString(),
                        audience = "skattekort-test",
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
                    listOf(
                        "bestill-skattekort",
                        "motta-skattekort-bestilling",
                    ).forEach { endepunkt ->
                        val respons =
                            client.post("/api/v1/skattekort/$endepunkt") {
                                bearerAuth(token)
                                contentType(ContentType.Application.Json)
                                setBody("{}")
                            }

                        respons.status shouldBe HttpStatusCode.Unauthorized
                    }
                }
            }
        }

        test("token med feil issuer gir 401 på begge skattekortendepunktene") {
            withMockOAuth2Server {
                val config =
                    TokenValidationConfig(
                        jwksUrl = URI(jwksUrl("default").toString()).toURL(),
                        issuer = issuerUrl("default").toString(),
                        audience = "skattekort-test",
                    )
                val token =
                    issueToken(
                        issuerId = "default",
                        audience = config.audience,
                        claims = mapOf("iss" to issuerUrl("annen-utsteder").toString()),
                    ).serialize()

                setupTestApplication(config) {
                    listOf(
                        "bestill-skattekort",
                        "motta-skattekort-bestilling",
                    ).forEach { endepunkt ->
                        val respons =
                            client.post("/api/v1/skattekort/$endepunkt") {
                                bearerAuth(token)
                                contentType(ContentType.Application.Json)
                                setBody("{}")
                            }

                        respons.status shouldBe HttpStatusCode.Unauthorized
                    }
                }
            }
        }

        test("token med ugyldig signatur gir 401 på begge skattekortendepunktene") {
            withMockOAuth2Server {
                val config =
                    TokenValidationConfig(
                        jwksUrl = URI(jwksUrl("default").toString()).toURL(),
                        issuer = issuerUrl("default").toString(),
                        audience = "skattekort-test",
                    )
                val deler = issueToken(issuerId = "default", audience = config.audience).serialize().split('.')
                val signatur = Base64.getUrlDecoder().decode(deler[2])
                signatur[0] = (signatur[0].toInt() xor 1).toByte()
                val ugyldigSignatur = Base64.getUrlEncoder().withoutPadding().encodeToString(signatur)
                val token = "${deler[0]}.${deler[1]}.$ugyldigSignatur"

                setupTestApplication(config) {
                    listOf(
                        "bestill-skattekort",
                        "motta-skattekort-bestilling",
                    ).forEach { endepunkt ->
                        val respons =
                            client.post("/api/v1/skattekort/$endepunkt") {
                                bearerAuth(token)
                                contentType(ContentType.Application.Json)
                                setBody("{}")
                            }

                        respons.status shouldBe HttpStatusCode.Unauthorized
                    }
                }
            }
        }

        test("manglende token gir 401 på begge skattekortendepunktene") {
            withMockOAuth2Server {
                val config =
                    TokenValidationConfig(
                        jwksUrl = URI(jwksUrl("default").toString()).toURL(),
                        issuer = issuerUrl("default").toString(),
                        audience = "skattekort-test",
                    )

                setupTestApplication(config) {
                    listOf(
                        "bestill-skattekort",
                        "motta-skattekort-bestilling",
                    ).forEach { endepunkt ->
                        val respons =
                            client.post("/api/v1/skattekort/$endepunkt") {
                                contentType(ContentType.Application.Json)
                                setBody("{}")
                            }

                        respons.status shouldBe HttpStatusCode.Unauthorized
                    }
                }
            }
        }
    })
