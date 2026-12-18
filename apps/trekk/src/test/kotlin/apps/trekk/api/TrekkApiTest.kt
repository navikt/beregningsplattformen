package apps.trekk.api

import java.math.BigDecimal
import java.time.LocalDate
import java.util.concurrent.Executors

import kotlin.time.Instant
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

import apps.trekk.TrekkService
import apps.trekk.config.requestValidationTrekkConfig
import apps.trekk.config.statusPageConfig
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.install
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.plugins.requestvalidation.RequestValidation
import io.ktor.server.routing.routing
import io.ktor.server.testing.testApplication
import io.mockk.Runs
import io.mockk.clearMocks
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import io.mockk.verify
import libs.authorization.requireAccess
import libs.kotlinx.KotlinxJson

private const val ENDPOINT = "$API_V1/$TREKK_VEDTAK"
private const val FODSELSNUMMER = "01019012345"

internal class TrekkApiTest :
    FunSpec({
        val service = mockk<TrekkService>()

        beforeEach {
            clearMocks(service)
            mockkStatic(ApplicationCall::requireAccess)
            every { any<ApplicationCall>().requireAccess(any()) } just Runs
        }

        afterEach {
            unmockkStatic(ApplicationCall::requireAccess)
        }

        test("gyldig oppslag gir 200 og returnerer trekkvedtak") {
            val forventetVedtak = trekkvedtakMedPeriodeOgFagområde()
            every { service.hentTrekkForBruker(FODSELSNUMMER) } returns listOf(forventetVedtak)

            testApplication {
                application {
                    trekkTestModule(service)
                }

                val response =
                    client.post(ENDPOINT) {
                        contentType(ContentType.Application.Json)
                        setBody(KotlinxJson.encodeToString(TrekkOppslagRequest(FODSELSNUMMER)))
                    }

                response.status shouldBe HttpStatusCode.OK
                val body = response.bodyAsText()
                val result = KotlinxJson.decodeFromString<List<TrekkVedtakResponse>>(body)
                result shouldBe listOf(forventetVedtak)

                val vedtak =
                    KotlinxJson
                        .parseToJsonElement(body)
                        .jsonArray
                        .single()
                        .jsonObject
                vedtak.keys shouldBe
                    setOf("id", "eksternTrekkId", "trekktypeKode", "belopSaldo", "gyldigTom", "datoPriFom", "trekkperioder", "fagomraader")

                val periode =
                    vedtak
                        .getValue("trekkperioder")
                        .jsonArray
                        .single()
                        .jsonObject
                periode.keys shouldBe setOf("datoFom", "datoTom", "sats", "satstype")

                val fagområde =
                    vedtak
                        .getValue("fagomraader")
                        .jsonArray
                        .single()
                        .jsonObject
                fagområde.keys shouldBe setOf("kode")
                body.contains(FODSELSNUMMER) shouldBe false
            }

            verify(exactly = 1) { service.hentTrekkForBruker(FODSELSNUMMER) }
        }

        test("tomt oppslag gir tom liste") {
            every { service.hentTrekkForBruker(FODSELSNUMMER) } returns emptyList()

            testApplication {
                application {
                    trekkTestModule(service)
                }

                val response =
                    client.post(ENDPOINT) {
                        contentType(ContentType.Application.Json)
                        setBody(KotlinxJson.encodeToString(TrekkOppslagRequest(FODSELSNUMMER)))
                    }

                response.status shouldBe HttpStatusCode.OK
                response.bodyAsText() shouldBe "[]"
            }
        }

        test("databaseoppslaget blokkerer ikke forespørselstråden") {
            Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { requestDispatcher ->
                val requestThread = withContext(requestDispatcher) { Thread.currentThread() }
                every { service.hentTrekkForBruker(FODSELSNUMMER) } answers {
                    Thread.currentThread() shouldNotBe requestThread
                    emptyList()
                }

                testApplication {
                    engine {
                        dispatcher = requestDispatcher
                    }
                    application {
                        trekkTestModule(service)
                    }

                    val response =
                        client.post(ENDPOINT) {
                            contentType(ContentType.Application.Json)
                            setBody(KotlinxJson.encodeToString(TrekkOppslagRequest(FODSELSNUMMER)))
                        }

                    response.status shouldBe HttpStatusCode.OK
                    response.bodyAsText() shouldBe "[]"
                }

                verify(exactly = 1) { service.hentTrekkForBruker(FODSELSNUMMER) }
            }
        }

        test("ugyldig JSON gir 400 uten serviceoppslag") {
            testApplication {
                application {
                    trekkTestModule(service)
                }

                val response =
                    client.post(ENDPOINT) {
                        contentType(ContentType.Application.Json)
                        setBody("{")
                    }

                response.status shouldBe HttpStatusCode.BadRequest
            }

            verify(exactly = 0) { service.hentTrekkForBruker(any()) }
        }

        test("manglende fødselsnummer gir 400 med JSON-feilobjekt") {
            testApplication {
                application {
                    trekkTestModule(service)
                }

                val response =
                    client.post(ENDPOINT) {
                        contentType(ContentType.Application.Json)
                        setBody("{}")
                    }

                response.status shouldBe HttpStatusCode.BadRequest
                response.contentType()?.withoutParameters() shouldBe ContentType.Application.Json

                val feil = KotlinxJson.parseToJsonElement(response.bodyAsText()).jsonObject
                feil.getValue("status").jsonPrimitive.int shouldBe 400
                feil.getValue("error").jsonPrimitive.content shouldBe "Bad Request"
                feil.getValue("message").jsonPrimitive.content shouldBe "Forespørselen har ugyldig format eller innhold"
                feil.getValue("path").jsonPrimitive.content shouldBe ENDPOINT
                Instant.parse(feil.getValue("timestamp").jsonPrimitive.content)
            }

            verify(exactly = 0) { service.hentTrekkForBruker(any()) }
        }

        test("fødselsnummer med feil lengde eller tegn gir 400 uten serviceoppslag") {
            testApplication {
                application {
                    trekkTestModule(service)
                }

                listOf("0101901234", "010190123456", "0101901234A").forEach { nummer ->
                    val response =
                        client.post(ENDPOINT) {
                            contentType(ContentType.Application.Json)
                            setBody(KotlinxJson.encodeToString(TrekkOppslagRequest(nummer)))
                        }

                    response.status shouldBe HttpStatusCode.BadRequest
                }
            }

            verify(exactly = 0) { service.hentTrekkForBruker(any()) }
        }

        test("text/plain gir 415 uten serviceoppslag") {
            testApplication {
                application {
                    trekkTestModule(service)
                }

                val response =
                    client.post(ENDPOINT) {
                        contentType(ContentType.Text.Plain)
                        setBody(KotlinxJson.encodeToString(TrekkOppslagRequest(FODSELSNUMMER)))
                    }

                response.status shouldBe HttpStatusCode.UnsupportedMediaType
            }

            verify(exactly = 0) { service.hentTrekkForBruker(any()) }
        }

        test("servicefeil gir 500 uten å vise interne feildetaljer") {
            val internFeilmelding = "Oppslag i databasen feilet"
            every { service.hentTrekkForBruker(FODSELSNUMMER) } throws IllegalStateException(internFeilmelding)

            testApplication {
                application {
                    trekkTestModule(service)
                }

                val response =
                    client.post(ENDPOINT) {
                        contentType(ContentType.Application.Json)
                        setBody(KotlinxJson.encodeToString(TrekkOppslagRequest(FODSELSNUMMER)))
                    }

                response.status shouldBe HttpStatusCode.InternalServerError
                response.contentType()?.withoutParameters() shouldBe ContentType.Application.Json

                val body = response.bodyAsText()
                val feil = KotlinxJson.parseToJsonElement(body).jsonObject
                feil.getValue("status").jsonPrimitive.int shouldBe 500
                feil.getValue("error").jsonPrimitive.content shouldBe "Internal Server Error"
                feil.getValue("message").jsonPrimitive.content shouldBe "En teknisk feil har oppstått"
                feil.getValue("path").jsonPrimitive.content shouldBe ENDPOINT
                Instant.parse(feil.getValue("timestamp").jsonPrimitive.content)
                body.contains(internFeilmelding) shouldBe false
            }

            verify(exactly = 1) { service.hentTrekkForBruker(FODSELSNUMMER) }
        }
    })

private fun Application.trekkTestModule(service: TrekkService) {
    install(ContentNegotiation) {
        json(KotlinxJson)
    }
    install(RequestValidation) {
        requestValidationTrekkConfig()
    }
    statusPageConfig()
    routing {
        trekkApi(service)
    }
}

private fun trekkvedtakMedPeriodeOgFagområde(): TrekkVedtakResponse {
    val dato = LocalDate.of(2026, 12, 1)
    return TrekkVedtakResponse(
        id = 1,
        eksternTrekkId = 2,
        trekktypeKode = "TEST",
        belopSaldo = BigDecimal("12.30"),
        gyldigTom = dato,
        datoPriFom = dato,
        trekkperioder = listOf(TrekkperiodeResponse(dato, null, BigDecimal("4.50"), "M")),
        fagomraader = listOf(TrekkFagomraadeResponse("AAP")),
    )
}
