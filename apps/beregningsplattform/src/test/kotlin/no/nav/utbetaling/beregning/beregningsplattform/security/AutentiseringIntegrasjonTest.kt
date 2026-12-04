package no.nav.utbetaling.beregning.beregningsplattform.security

import java.net.URI
import java.time.Instant
import java.util.Base64
import javax.sql.DataSource

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication
import io.mockk.mockk
import libs.auth.AzureConfig

import no.nav.security.mock.oauth2.withMockOAuth2Server
import no.nav.utbetaling.beregning.beregningsplattform.config.ApplicationState
import no.nav.utbetaling.beregning.beregningsplattform.config.commonConfig
import no.nav.utbetaling.beregning.beregningsplattform.config.routingConfig
import no.nav.utbetaling.beregning.skattekort.Skattekort

internal class AutentiseringIntegrasjonTest :
    FunSpec({
        val dataSource = mockk<DataSource>()
        val skattekort = mockk<Skattekort>(relaxed = true)

        test("gyldig token slipper gjennom autentisering på begge skattekortendepunktene") {
            withMockOAuth2Server {
                val config =
                    AzureConfig(
                        tokenEndpoint = URI(tokenEndpointUrl("default").toString()).toURL(),
                        jwks = URI(jwksUrl("default").toString()).toURL(),
                        issuer = issuerUrl("default").toString(),
                        clientId = "skattekort-test",
                        clientSecret = "ubrukt-testverdi",
                    )
                val token = issueToken(issuerId = "default", audience = config.clientId).serialize()

                testApplication {
                    application {
                        commonConfig(config)
                        routingConfig(ApplicationState(), dataSource, skattekort)
                    }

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
                    AzureConfig(
                        tokenEndpoint = URI(tokenEndpointUrl("default").toString()).toURL(),
                        jwks = URI(jwksUrl("default").toString()).toURL(),
                        issuer = issuerUrl("default").toString(),
                        clientId = "skattekort-test",
                        clientSecret = "ubrukt-testverdi",
                    )
                val tokenMedFeilAudience = issueToken(issuerId = "default", audience = "annen-tjeneste").serialize()

                testApplication {
                    application {
                        commonConfig(config)
                        routingConfig(ApplicationState(), dataSource, skattekort)
                    }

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
                    AzureConfig(
                        tokenEndpoint = URI(tokenEndpointUrl("default").toString()).toURL(),
                        jwks = URI(jwksUrl("default").toString()).toURL(),
                        issuer = issuerUrl("default").toString(),
                        clientId = "skattekort-test",
                        clientSecret = "",
                    )
                val utstedtTidspunkt = Instant.now().minusSeconds(7200).epochSecond
                val token =
                    issueToken(
                        issuerId = "default",
                        audience = config.clientId,
                        claims = mapOf("iat" to utstedtTidspunkt, "nbf" to utstedtTidspunkt),
                        expiry = -3600,
                    ).serialize()

                testApplication {
                    application {
                        commonConfig(config)
                        routingConfig(ApplicationState(), dataSource, skattekort)
                    }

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
                    AzureConfig(
                        tokenEndpoint = URI(tokenEndpointUrl("default").toString()).toURL(),
                        jwks = URI(jwksUrl("default").toString()).toURL(),
                        issuer = issuerUrl("default").toString(),
                        clientId = "skattekort-test",
                        clientSecret = "",
                    )
                val token =
                    issueToken(
                        issuerId = "default",
                        audience = config.clientId,
                        claims = mapOf("iss" to issuerUrl("annen-utsteder").toString()),
                    ).serialize()

                testApplication {
                    application {
                        commonConfig(config)
                        routingConfig(ApplicationState(), dataSource, skattekort)
                    }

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
                    AzureConfig(
                        tokenEndpoint = URI(tokenEndpointUrl("default").toString()).toURL(),
                        jwks = URI(jwksUrl("default").toString()).toURL(),
                        issuer = issuerUrl("default").toString(),
                        clientId = "skattekort-test",
                        clientSecret = "",
                    )
                val deler = issueToken(issuerId = "default", audience = config.clientId).serialize().split('.')
                val signatur = Base64.getUrlDecoder().decode(deler[2])
                signatur[0] = (signatur[0].toInt() xor 1).toByte()
                val ugyldigSignatur = Base64.getUrlEncoder().withoutPadding().encodeToString(signatur)
                val token = "${deler[0]}.${deler[1]}.$ugyldigSignatur"

                testApplication {
                    application {
                        commonConfig(config)
                        routingConfig(ApplicationState(), dataSource, skattekort)
                    }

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
                    AzureConfig(
                        tokenEndpoint = URI(tokenEndpointUrl("default").toString()).toURL(),
                        jwks = URI(jwksUrl("default").toString()).toURL(),
                        issuer = issuerUrl("default").toString(),
                        clientId = "skattekort-test",
                        clientSecret = "ubrukt-testverdi",
                    )

                testApplication {
                    application {
                        commonConfig(config)
                        routingConfig(ApplicationState(), dataSource, skattekort)
                    }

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
