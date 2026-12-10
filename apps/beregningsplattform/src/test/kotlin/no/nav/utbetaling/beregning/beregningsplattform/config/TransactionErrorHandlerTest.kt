package no.nav.utbetaling.beregning.beregningsplattform.config

import kotlin.time.Instant
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import io.ktor.server.testing.testApplication
import io.mockk.coEvery
import io.mockk.mockk
import libs.jdbc.Transactions
import libs.kotlinx.KotlinxJson
import libs.tokenclient.AzureTokenClient

import no.nav.utbetaling.beregning.skattekort.Skattekort
import no.nav.utbetaling.beregning.skattekort.skattekortApi

class TransactionErrorHandlerTest :
    FunSpec({
        test("manglende transaksjon gir trygg 503 uten innholdsforhandling") {
            testApplication {
                application {
                    installTransactionErrorHandler()
                    routing {
                        get("/transaksjon") {
                            Transactions.currentTransaction()
                        }
                    }
                }

                client.get("/transaksjon?skjult=verdi").shouldBeTransactionUnavailable(
                    "/transaksjon",
                    "Transaksjons-håndteringsfeil funnet. Meld feil til systemeier.",
                )
            }
        }

        test("andre tilstandsfeil håndteres ikke som transaksjonsfeil") {
            val failure = IllegalStateException("tekniske detaljer")
            testApplication {
                application {
                    installTransactionErrorHandler()
                    routing {
                        get("/feil") { throw failure }
                    }
                }

                val response = client.get("/feil")
                response.status shouldBe HttpStatusCode.InternalServerError
                response.contentType()?.withoutParameters() shouldNotBe ContentType.Application.Json
            }
        }

        test("kansellert asynkron tilgang blir ikke 503") {
            testApplication {
                application {
                    installTransactionErrorHandler()
                    routing {
                        get("/kansellert") {
                            coroutineScope {
                                async {
                                    cancel()
                                    Transactions.currentTransaction()
                                }.await()
                            }
                        }
                    }
                }

                val response = client.get("/kansellert")
                response.status shouldBe HttpStatusCode.InternalServerError
                response.contentType()?.withoutParameters() shouldNotBe ContentType.Application.Json
            }
        }

        test("global håndtering og skattekortruten gir én trygg 503 sammen") {
            val tokenClient = mockk<AzureTokenClient>()
            coEvery { tokenClient.getClientCredentialsToken(any()) } coAnswers {
                Transactions.currentTransaction()
                error("Skal ikke nås")
            }
            Skattekort(
                transactions = mockk<Transactions>(),
                config = mapOf("SKATTEKORT_API_URL" to "http://localhost", "SKATTEKORT_API_SCOPE" to "skattekort"),
                azureTokenClient = tokenClient,
                migrate = { _, _ -> },
            ).use { skattekort ->
                testApplication {
                    application {
                        installTransactionErrorHandler()
                        installContentNegotiation()
                        routing { skattekortApi(skattekort) }
                    }

                    client
                        .post("/api/v1/skattekort/bestill-skattekort") {
                            contentType(ContentType.Application.Json)
                            setBody("""{"personIdent":"00000000000","aar":2026}""")
                        }.shouldBeTransactionUnavailable(
                            "/api/v1/skattekort/bestill-skattekort",
                            "Tjenesten er midlertidig utilgjengelig. Prøv igjen senere.",
                        )
                }
            }
        }
    })

private suspend fun HttpResponse.shouldBeTransactionUnavailable(
    path: String,
    message: String,
) {
    status shouldBe HttpStatusCode.ServiceUnavailable
    contentType()?.withoutParameters() shouldBe ContentType.Application.Json
    val error = KotlinxJson.parseToJsonElement(bodyAsText()).jsonObject
    error.keys shouldBe setOf("timestamp", "status", "error", "message", "path")
    Instant.parse(error.getValue("timestamp").jsonPrimitive.content)
    error.getValue("status").jsonPrimitive.content shouldBe "503"
    error.getValue("error").jsonPrimitive.content shouldBe "Service Unavailable"
    error.getValue("message").jsonPrimitive.content shouldBe message
    error.getValue("path").jsonPrimitive.content shouldBe path
}
