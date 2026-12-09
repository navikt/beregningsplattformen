package no.nav.utbetaling.beregning.trekk.api

import java.math.BigDecimal
import java.time.LocalDate

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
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

import no.nav.utbetaling.beregning.trekk.TrekkService
import no.nav.utbetaling.beregning.trekk.config.requestValidationTrekkConfig
import no.nav.utbetaling.beregning.trekk.config.statusPageConfig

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
            val forventetVedtak = testVedtak()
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

private fun testVedtak(): TrekkVedtakResponse {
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
