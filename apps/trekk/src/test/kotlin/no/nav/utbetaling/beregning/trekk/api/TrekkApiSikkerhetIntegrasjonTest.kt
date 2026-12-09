package no.nav.utbetaling.beregning.trekk.api

import java.time.Instant
import java.util.Base64

import com.nimbusds.jose.crypto.RSASSASigner
import com.nimbusds.jwt.JWTClaimsSet
import com.nimbusds.jwt.SignedJWT
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.ktor.http.HttpStatusCode
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify

import no.nav.security.mock.oauth2.OAuth2Config
import no.nav.security.mock.oauth2.token.KeyProvider
import no.nav.security.mock.oauth2.token.OAuth2TokenProvider
import no.nav.security.mock.oauth2.withMockOAuth2Server
import no.nav.utbetaling.beregning.trekk.TrekkService

private const val CLIENT_ID = "trekk-api-test"
private const val FODSELSNUMMER = "01019012345"

internal class TrekkApiSikkerhetIntegrasjonTest :
    FunSpec({
        test("manglende token gir 401 uten serviceoppslag") {
            withMockOAuth2Server {
                val service = mockk<TrekkService>()

                setupTestApplication(wellKnownUrl("default").toString(), service) {
                    postOppslag(token = null).status shouldBe HttpStatusCode.Unauthorized
                }

                verify(exactly = 0) { service.hentTrekkForBruker(any()) }
            }
        }

        test("ugyldig signatur, issuer, audience og utløpt token gir 401") {
            withMockOAuth2Server {
                val service = mockk<TrekkService>()
                val standardToken = issueToken(issuerId = "default", audience = CLIENT_ID).serialize()
                val deler = standardToken.split('.')
                val signatur = Base64.getUrlDecoder().decode(deler[2])
                signatur[0] = (signatur[0].toInt() xor 1).toByte()
                val ugyldigSignatur = Base64.getUrlEncoder().withoutPadding().encodeToString(signatur)
                val tokenMedUgyldigSignatur = "${deler[0]}.${deler[1]}.$ugyldigSignatur"
                val utstedtTidspunkt = Instant.now().minusSeconds(7200).epochSecond
                val ugyldigeTokener =
                    listOf(
                        tokenMedUgyldigSignatur,
                        issueToken(
                            issuerId = "default",
                            audience = CLIENT_ID,
                            claims = mapOf("iss" to issuerUrl("annen-utsteder").toString()),
                        ).serialize(),
                        issueToken(issuerId = "default", audience = "annen-tjeneste").serialize(),
                        issueToken(
                            issuerId = "default",
                            audience = CLIENT_ID,
                            claims = mapOf("iat" to utstedtTidspunkt, "nbf" to utstedtTidspunkt),
                            expiry = -3600,
                        ).serialize(),
                    )

                setupTestApplication(wellKnownUrl("default").toString(), service) {
                    ugyldigeTokener.forEach { token ->
                        postOppslag(token).status shouldBe HttpStatusCode.Unauthorized
                    }
                }

                verify(exactly = 0) { service.hentTrekkForBruker(any()) }
            }
        }

        test("app-token utløpt for 10 sekunder siden godtas med leeway") {
            withMockOAuth2Server {
                val service = mockk<TrekkService>()
                every { service.hentTrekkForBruker(FODSELSNUMMER) } returns emptyList()
                val utstedtTidspunkt = Instant.now().minusSeconds(120).epochSecond
                val token =
                    issueToken(
                        issuerId = "default",
                        audience = CLIENT_ID,
                        claims =
                            mapOf(
                                "idtyp" to "app",
                                "roles" to listOf("trekk:read"),
                                "iat" to utstedtTidspunkt,
                                "nbf" to utstedtTidspunkt,
                            ),
                        expiry = -10,
                    ).serialize()

                setupTestApplication(wellKnownUrl("default").toString(), service) {
                    postOppslag(token).status shouldBe HttpStatusCode.OK
                }

                verify(exactly = 1) { service.hentTrekkForBruker(FODSELSNUMMER) }
            }
        }

        test("app-token utløpt for 60 sekunder siden gir 401 uten serviceoppslag") {
            withMockOAuth2Server {
                val service = mockk<TrekkService>()
                val utstedtTidspunkt = Instant.now().minusSeconds(120).epochSecond
                val token =
                    issueToken(
                        issuerId = "default",
                        audience = CLIENT_ID,
                        claims =
                            mapOf(
                                "idtyp" to "app",
                                "roles" to listOf("trekk:read"),
                                "iat" to utstedtTidspunkt,
                                "nbf" to utstedtTidspunkt,
                            ),
                        expiry = -60,
                    ).serialize()

                setupTestApplication(wellKnownUrl("default").toString(), service) {
                    verifyNoSensitiveLogs(token) {
                        postOppslag(token).status shouldBe HttpStatusCode.Unauthorized
                    }
                }

                verify(exactly = 0) { service.hentTrekkForBruker(any()) }
            }
        }

        test("app-token uten exp gir 401 uten serviceoppslag") {
            val keyProvider = KeyProvider()
            withMockOAuth2Server(OAuth2Config(tokenProvider = OAuth2TokenProvider(keyProvider))) {
                val service = mockk<TrekkService>()
                val gyldigToken = issueToken(issuerId = "default", audience = CLIENT_ID)
                val claimsUtenExp = JWTClaimsSet.Builder(gyldigToken.jwtClaimsSet).expirationTime(null).build()
                val token =
                    SignedJWT(gyldigToken.header, claimsUtenExp)
                        .apply { sign(RSASSASigner(keyProvider.signingKey("default").toRSAKey())) }
                        .serialize()

                SignedJWT.parse(token).jwtClaimsSet.expirationTime shouldBe null

                setupTestApplication(wellKnownUrl("default").toString(), service) {
                    verifyNoSensitiveLogs(token) {
                        postOppslag(token).status shouldBe HttpStatusCode.Unauthorized
                    }
                }

                verify(exactly = 0) { service.hentTrekkForBruker(any()) }
            }
        }

        test("app-token med iat etter exp gir 401 uten serviceoppslag") {
            withMockOAuth2Server {
                val service = mockk<TrekkService>()
                val naa = Instant.now().epochSecond
                val token =
                    issueToken(
                        issuerId = "default",
                        audience = CLIENT_ID,
                        claims =
                            mapOf(
                                "idtyp" to "app",
                                "roles" to listOf("trekk:read"),
                                "iat" to naa + 3600,
                                "nbf" to naa - 120,
                            ),
                        expiry = 60,
                    ).serialize()

                setupTestApplication(wellKnownUrl("default").toString(), service) {
                    verifyNoSensitiveLogs(token) {
                        postOppslag(token).status shouldBe HttpStatusCode.Unauthorized
                    }
                }

                verify(exactly = 0) { service.hentTrekkForBruker(any()) }
            }
        }

        test("brukertoken og app-token uten riktig trekkrolle gir 403") {
            withMockOAuth2Server {
                val service = mockk<TrekkService>()
                val ugyldigeTokener =
                    listOf(
                        issueToken(
                            issuerId = "default",
                            audience = CLIENT_ID,
                            claims = mapOf("idtyp" to "user", "roles" to listOf("trekk:read")),
                        ).serialize(),
                        issueToken(
                            issuerId = "default",
                            audience = CLIENT_ID,
                            claims = mapOf("roles" to listOf("trekk:read")),
                        ).serialize(),
                        issueToken(
                            issuerId = "default",
                            audience = CLIENT_ID,
                            claims = mapOf("idtyp" to "app", "roles" to emptyList<String>()),
                        ).serialize(),
                        issueToken(
                            issuerId = "default",
                            audience = CLIENT_ID,
                            claims = mapOf("idtyp" to "app", "roles" to listOf("trekk:read:extra")),
                        ).serialize(),
                    )

                setupTestApplication(wellKnownUrl("default").toString(), service) {
                    ugyldigeTokener.forEach { token ->
                        postOppslag(token).status shouldBe HttpStatusCode.Forbidden
                    }
                }

                verify(exactly = 0) { service.hentTrekkForBruker(any()) }
            }
        }
    })
