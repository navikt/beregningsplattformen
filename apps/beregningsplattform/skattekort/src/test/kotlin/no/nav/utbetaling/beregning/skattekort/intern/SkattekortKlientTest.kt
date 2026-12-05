package no.nav.utbetaling.beregning.skattekort.intern

import java.io.IOException

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import io.mockk.clearMocks
import io.mockk.coEvery
import io.mockk.mockk
import libs.kotlinx.KotlinxJson
import libs.tokenclient.AzureToken
import libs.tokenclient.AzureTokenClient
import libs.tokenclient.TokenProviderUnavailable
import libs.tokenclient.TokenRequestRejected

import no.nav.utbetaling.beregning.skattekort.TestUtil.readFromResource
import no.nav.utbetaling.beregning.skattekort.TestUtil.skattekortMockEngine

internal class SkattekortKlientTest :
    FunSpec({
        val azureTokenClient = mockk<AzureTokenClient>()

        beforeEach {
            clearMocks(azureTokenClient)
            coEvery { azureTokenClient.getClientCredentialsToken(any()) } returns AzureToken(3600, "syntetisk-token")
        }

        test("bestilling sendes som JSON med POST til skattekorttjenesten") {
            val bestilling = KotlinxJson.decodeFromString<SkattekortBestillingRequest>("bestill-skattekort.json".readFromResource())

            skattekortMockEngine(body = "motta-skattekort-bestilling.json".readFromResource()).use { engine ->
                HttpClient(engine) {
                    install(ContentNegotiation) {
                        json(KotlinxJson)
                    }
                }.use { httpKlient ->
                    val skattekortKlient = SkattekortKlient("https://skattekort.test", "api://skattekort/.default", azureTokenClient, httpKlient)

                    skattekortKlient.bestillSkattekort(bestilling)

                    engine.requestHistory shouldHaveSize 1
                    val forespørsel = engine.requestHistory.single()
                    forespørsel.url.toString() shouldBe "https://skattekort.test/api/v1/skattekort/bestille"
                    forespørsel.method shouldBe HttpMethod.Post
                    forespørsel.headers[HttpHeaders.Authorization] shouldBe "Bearer syntetisk-token"
                    KotlinxJson.decodeFromString<SkattekortBestillingRequest>(
                        forespørsel.body.toByteArray().decodeToString(),
                    ) shouldBe bestilling
                }
            }
        }

        test("bestilling stoppes uten HTTP-kall når Entra ID avviser tokenforespørselen") {
            val bestilling = KotlinxJson.decodeFromString<SkattekortBestillingRequest>("bestill-skattekort.json".readFromResource())
            coEvery { azureTokenClient.getClientCredentialsToken(any()) } returns TokenRequestRejected(401)

            skattekortMockEngine(body = "motta-skattekort-bestilling.json".readFromResource()).use { engine ->
                HttpClient(engine) {
                    install(ContentNegotiation) {
                        json(KotlinxJson)
                    }
                }.use { httpKlient ->
                    val skattekortKlient = SkattekortKlient("https://skattekort.test", "api://skattekort/.default", azureTokenClient, httpKlient)

                    val feil =
                        shouldThrow<IllegalStateException> {
                            skattekortKlient.bestillSkattekort(bestilling)
                        }

                    feil.message shouldBe "Entra ID avviste tokenforespørselen: HTTP 401"
                    engine.requestHistory shouldHaveSize 0
                }
            }
        }

        test("bestilling stoppes uten HTTP-kall når Entra ID er utilgjengelig") {
            val bestilling = KotlinxJson.decodeFromString<SkattekortBestillingRequest>("bestill-skattekort.json".readFromResource())
            coEvery { azureTokenClient.getClientCredentialsToken(any()) } returns TokenProviderUnavailable()

            skattekortMockEngine(body = "motta-skattekort-bestilling.json".readFromResource()).use { engine ->
                HttpClient(engine) {
                    install(ContentNegotiation) {
                        json(KotlinxJson)
                    }
                }.use { httpKlient ->
                    val skattekortKlient = SkattekortKlient("https://skattekort.test", "api://skattekort/.default", azureTokenClient, httpKlient)

                    val feil =
                        shouldThrow<IllegalStateException> {
                            skattekortKlient.bestillSkattekort(bestilling)
                        }

                    feil.message shouldBe "Entra ID er utilgjengelig"
                    engine.requestHistory shouldHaveSize 0
                }
            }
        }

        test("feilsvar fra skattekorttjenesten gir en feil med HTTP-statusen") {
            val bestilling = KotlinxJson.decodeFromString<SkattekortBestillingRequest>("bestill-skattekort.json".readFromResource())

            skattekortMockEngine(
                body = "motta-skattekort-bestilling.json".readFromResource(),
                status = HttpStatusCode.ServiceUnavailable,
            ).use { engine ->
                HttpClient(engine) {
                    install(ContentNegotiation) {
                        json(KotlinxJson)
                    }
                }.use { httpKlient ->
                    val skattekortKlient = SkattekortKlient("https://skattekort.test", "api://skattekort/.default", azureTokenClient, httpKlient)

                    val feil =
                        shouldThrow<IllegalStateException> {
                            skattekortKlient.bestillSkattekort(bestilling)
                        }

                    feil.message shouldBe "Feil ved bestilling av skattekort: HTTP 503"
                }
            }
        }

        test("forbindelsesfeil gir SkattekortUtilgjengeligException med opprinnelig årsak") {
            val bestilling = KotlinxJson.decodeFromString<SkattekortBestillingRequest>("bestill-skattekort.json".readFromResource())
            val forbindelsesfeil = IOException("Syntetisk forbindelsesfeil")

            MockEngine { throw forbindelsesfeil }.use { engine ->
                HttpClient(engine) {
                    install(ContentNegotiation) {
                        json(KotlinxJson)
                    }
                }.use { httpKlient ->
                    val skattekortKlient = SkattekortKlient("https://skattekort.test", "api://skattekort/.default", azureTokenClient, httpKlient)

                    val feil =
                        shouldThrow<SkattekortUtilgjengeligException> {
                            skattekortKlient.bestillSkattekort(bestilling)
                        }

                    feil.cause shouldBe forbindelsesfeil
                }
            }
        }
    })
