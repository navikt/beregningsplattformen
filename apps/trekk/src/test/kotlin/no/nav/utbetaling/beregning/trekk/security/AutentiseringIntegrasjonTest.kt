package no.nav.utbetaling.beregning.trekk.security

import java.net.URI
import java.time.Instant
import java.util.Base64

import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import io.mockk.clearMocks
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import libs.authentication.TokenValidationConfig
import libs.kotlinx.KotlinxJson

import no.nav.security.mock.oauth2.MockOAuth2Server
import no.nav.security.mock.oauth2.withMockOAuth2Server
import no.nav.utbetaling.beregning.trekk.TrekkService
import no.nav.utbetaling.beregning.trekk.api.TrekkOppslagRequest
import no.nav.utbetaling.beregning.trekk.config.ApplicationState
import no.nav.utbetaling.beregning.trekk.config.commonConfig
import no.nav.utbetaling.beregning.trekk.config.routingConfig

private const val AUDIENCE = "trekk-test"
private const val SYNTETISK_PERSONIDENT = "27819697588"
private val trekkRolle = mapOf("idtyp" to "app", "roles" to listOf("trekk-read"))

internal class AutentiseringIntegrasjonTest :
    FunSpec({
        val service = mockk<TrekkService>()
        val oppslag = TrekkOppslagRequest(SYNTETISK_PERSONIDENT)

        beforeEach {
            clearMocks(service)
        }

        fun setupTestApplication(
            config: TokenValidationConfig,
            testblock: suspend ApplicationTestBuilder.() -> Unit,
        ) = testApplication {
            application {
                val applicationState = ApplicationState()
                commonConfig(config)
                routingConfig(service, applicationState, readynessCheck = { applicationState.ready })
            }
            testblock()
        }

        test("gyldig app-token med trekk-read gir 200 og kaller trekkservicen") {
            withMockOAuth2Server {
                every { service.hentTrekkForBruker(SYNTETISK_PERSONIDENT) } returns emptyList()
                val token = m2mTokenMedTrekkrolle()

                setupTestApplication(tokenValidationConfig()) {
                    val respons =
                        client.post("/api/v1/trekkvedtak") {
                            bearerAuth(token)
                            contentType(ContentType.Application.Json)
                            setBody(KotlinxJson.encodeToString(oppslag))
                        }

                    respons.status shouldBe HttpStatusCode.OK
                }

                verify(exactly = 1) { service.hentTrekkForBruker(SYNTETISK_PERSONIDENT) }
            }
        }

        test("gyldig app-token med ugyldig fødselsnummer gir 400 uten serviceoppslag") {
            withMockOAuth2Server {
                val token = m2mTokenMedTrekkrolle()

                setupTestApplication(tokenValidationConfig()) {
                    val respons =
                        client.post("/api/v1/trekkvedtak") {
                            bearerAuth(token)
                            contentType(ContentType.Application.Json)
                            setBody(KotlinxJson.encodeToString(TrekkOppslagRequest("123")))
                        }

                    respons.status shouldBe HttpStatusCode.BadRequest
                }

                verify(exactly = 0) { service.hentTrekkForBruker(any()) }
            }
        }

        test("ugyldig token eller feil audience gir 401 uten serviceoppslag") {
            withMockOAuth2Server {
                val tokenMedFeilAudience = m2mTokenMedTrekkrolle(audience = "annen-tjeneste")

                setupTestApplication(tokenValidationConfig()) {
                    listOf("ugyldig-token", tokenMedFeilAudience).forEach { token ->
                        val respons =
                            client.post("/api/v1/trekkvedtak") {
                                bearerAuth(token)
                                contentType(ContentType.Application.Json)
                                setBody(KotlinxJson.encodeToString(oppslag))
                            }

                        respons.status shouldBe HttpStatusCode.Unauthorized
                    }
                }

                verify(exactly = 0) { service.hentTrekkForBruker(any()) }
            }
        }

        test("utløpt token gir 401 uten serviceoppslag") {
            withMockOAuth2Server {
                val token = utløptM2mToken()

                setupTestApplication(tokenValidationConfig()) {
                    val respons =
                        client.post("/api/v1/trekkvedtak") {
                            bearerAuth(token)
                            contentType(ContentType.Application.Json)
                            setBody(KotlinxJson.encodeToString(oppslag))
                        }

                    respons.status shouldBe HttpStatusCode.Unauthorized
                }

                verify(exactly = 0) { service.hentTrekkForBruker(any()) }
            }
        }

        test("token med feil issuer gir 401 uten serviceoppslag") {
            withMockOAuth2Server {
                val token = m2mTokenMedFeilIssuer()

                setupTestApplication(tokenValidationConfig()) {
                    val respons =
                        client.post("/api/v1/trekkvedtak") {
                            bearerAuth(token)
                            contentType(ContentType.Application.Json)
                            setBody(KotlinxJson.encodeToString(oppslag))
                        }

                    respons.status shouldBe HttpStatusCode.Unauthorized
                }

                verify(exactly = 0) { service.hentTrekkForBruker(any()) }
            }
        }

        test("token med ugyldig signatur gir 401 uten serviceoppslag") {
            withMockOAuth2Server {
                val token = m2mTokenMedUgyldigSignatur()

                setupTestApplication(tokenValidationConfig()) {
                    val respons =
                        client.post("/api/v1/trekkvedtak") {
                            bearerAuth(token)
                            contentType(ContentType.Application.Json)
                            setBody(KotlinxJson.encodeToString(oppslag))
                        }

                    respons.status shouldBe HttpStatusCode.Unauthorized
                }

                verify(exactly = 0) { service.hentTrekkForBruker(any()) }
            }
        }

        test("manglende token gir 401 uten serviceoppslag") {
            withMockOAuth2Server {
                setupTestApplication(tokenValidationConfig()) {
                    val respons =
                        client.post("/api/v1/trekkvedtak") {
                            contentType(ContentType.Application.Json)
                            setBody(KotlinxJson.encodeToString(oppslag))
                        }

                    respons.status shouldBe HttpStatusCode.Unauthorized
                }

                verify(exactly = 0) { service.hentTrekkForBruker(any()) }
            }
        }

        test("gyldig app-token med feil rolle gir 403 med JSON-feilobjekt") {
            withMockOAuth2Server {
                val token = m2mTokenMedFeilRolle()

                setupTestApplication(tokenValidationConfig()) {
                    val respons =
                        client.post("/api/v1/trekkvedtak") {
                            bearerAuth(token)
                            contentType(ContentType.Application.Json)
                            setBody(KotlinxJson.encodeToString(oppslag))
                        }

                    respons.status shouldBe HttpStatusCode.Forbidden
                    respons.contentType()?.withoutParameters() shouldBe ContentType.Application.Json

                    val feil = KotlinxJson.parseToJsonElement(respons.bodyAsText()).jsonObject
                    feil.getValue("status").jsonPrimitive.int shouldBe 403
                    feil.getValue("error").jsonPrimitive.content shouldBe "Forbidden"
                    feil.getValue("message").jsonPrimitive.content shouldBe "Du har ikke tilgang til å utføre denne handlingen"
                    feil.getValue("path").jsonPrimitive.content shouldBe "/api/v1/trekkvedtak"
                    Instant.parse(feil.getValue("timestamp").jsonPrimitive.content)
                }

                verify(exactly = 0) { service.hentTrekkForBruker(any()) }
            }
        }

        test("app-token uten roller og brukertoken med trekk-read gir 403 uten serviceoppslag") {
            withMockOAuth2Server {
                val tokens =
                    listOf(
                        m2mTokenUtenRoller(),
                        oboTokenMedTrekkrolle(),
                    )

                setupTestApplication(tokenValidationConfig()) {
                    tokens.forEach { token ->
                        val respons =
                            client.post("/api/v1/trekkvedtak") {
                                bearerAuth(token)
                                contentType(ContentType.Application.Json)
                                setBody(KotlinxJson.encodeToString(oppslag))
                            }

                        respons.status shouldBe HttpStatusCode.Forbidden
                    }
                }

                verify(exactly = 0) { service.hentTrekkForBruker(any()) }
            }
        }
    })

private fun MockOAuth2Server.m2mTokenMedTrekkrolle(audience: String = AUDIENCE): String = issueToken(issuerId = "default", audience = audience, claims = trekkRolle).serialize()

private fun MockOAuth2Server.utløptM2mToken(): String {
    val utstedtTidspunkt = Instant.now().minusSeconds(7200).epochSecond
    return issueToken(
        issuerId = "default",
        audience = AUDIENCE,
        claims = trekkRolle + mapOf("iat" to utstedtTidspunkt, "nbf" to utstedtTidspunkt),
        expiry = -3600,
    ).serialize()
}

private fun MockOAuth2Server.m2mTokenMedFeilIssuer(): String =
    issueToken(
        issuerId = "default",
        audience = AUDIENCE,
        claims = trekkRolle + ("iss" to issuerUrl("annen-utsteder").toString()),
    ).serialize()

private fun MockOAuth2Server.m2mTokenMedUgyldigSignatur(): String {
    val (header, payload, kodetSignatur) = m2mTokenMedTrekkrolle().split('.')
    val signatur = Base64.getUrlDecoder().decode(kodetSignatur)
    signatur[0] = (signatur[0].toInt() xor 1).toByte()
    return "$header.$payload.${Base64.getUrlEncoder().withoutPadding().encodeToString(signatur)}"
}

private fun MockOAuth2Server.m2mTokenUtenRoller(): String =
    issueToken(
        issuerId = "default",
        audience = AUDIENCE,
        claims = mapOf("idtyp" to "app"),
    ).serialize()

private fun MockOAuth2Server.m2mTokenMedFeilRolle(): String =
    issueToken(
        issuerId = "default",
        audience = AUDIENCE,
        claims = mapOf("idtyp" to "app", "roles" to listOf("annen-rolle")),
    ).serialize()

private fun MockOAuth2Server.oboTokenMedTrekkrolle(): String =
    issueToken(
        issuerId = "default",
        audience = AUDIENCE,
        claims = trekkRolle + mapOf("idtyp" to "user", "NAVident" to "X123456", "scp" to "other.scope"),
    ).serialize()

private fun MockOAuth2Server.tokenValidationConfig(): TokenValidationConfig =
    TokenValidationConfig(
        jwksUrl = URI(jwksUrl("default").toString()).toURL(),
        issuer = issuerUrl("default").toString(),
        audience = AUDIENCE,
    )
