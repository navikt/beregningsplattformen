package apps.lab.backend.api

import java.time.LocalDate

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

import apps.lab.backend.beregning.BeregningService
import apps.lab.backend.beregning.Beregningsresultat
import apps.lab.backend.beregning.Oppdragsfeil
import apps.lab.backend.beregning.Oppdragstidslinjeresultat
import apps.lab.backend.config.installContentNegotiation
import apps.lab.backend.config.installProblemDetails
import apps.lab.backend.dto.BeregningstidslinjeDTO
import apps.lab.backend.dto.OppdragstidslinjeDTO
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.application.Application
import io.ktor.server.routing.routing
import io.ktor.server.testing.testApplication
import io.mockk.clearMocks
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import libs.kotlinx.KotlinxJson
import libs.oppdrag.UgyldigInnsendingException

internal class BeregningApiTest :
    FunSpec({
        val beregningService = mockk<BeregningService>()

        beforeEach {
            clearMocks(beregningService)
        }

        test("beregning gir 200 og sender forespørselen videre til servicen") {
            every { beregningService.beregn(any()) } returns
                Beregningsresultat.Beregnet(
                    oppdragstidslinje = OppdragstidslinjeDTO(emptyList()),
                    beregningstidslinje = BeregningstidslinjeDTO(emptyList()),
                )

            testApplication {
                application {
                    beregningTestModule(beregningService)
                }

                val respons =
                    client.post("$API_V1/beregn") {
                        contentType(ContentType.Application.Json)
                        setBody("""{"fom":"2026-01-01","xml":["<oppdrag/>"]}""")
                    }

                respons.status shouldBe HttpStatusCode.OK
                KotlinxJson.parseToJsonElement(respons.bodyAsText()) shouldBe
                    KotlinxJson.parseToJsonElement("""{"oppdragstidslinje":{"kjeder":[]},"beregningstidslinje":{"beregninger":[]}}""")
            }

            verify(exactly = 1) {
                beregningService.beregn(
                    withArg { forespørsel ->
                        forespørsel.fom shouldBe LocalDate.of(2026, 1, 1)
                        forespørsel.xml shouldBe listOf("<oppdrag/>")
                    },
                )
            }
        }

        test("ugyldig JSON gir Problem Details med 400 uten at servicen kalles") {
            testApplication {
                application {
                    beregningTestModule(beregningService)
                }

                val respons =
                    client.post("$API_V1/beregn") {
                        contentType(ContentType.Application.Json)
                        setBody("{")
                    }

                respons.status shouldBe HttpStatusCode.BadRequest
                respons.contentType()?.withoutParameters() shouldBe ContentType("application", "problem+json")
                val problem = KotlinxJson.parseToJsonElement(respons.bodyAsText())
                problem shouldBe
                    buildJsonObject {
                        put("title", "Ugyldig forespørsel")
                        put("status", 400)
                        put("detail", "Kontroller formatet og innholdet i forespørselen.")
                    }
            }

            verify(exactly = 0) { beregningService.beregn(any()) }
        }

        test("ugyldig oppdrags-XML gir 400 med årsakskjeden frem til ugyldig innsending") {
            val ugyldigInnsending =
                shouldThrow<UgyldigInnsendingException> {
                    UgyldigInnsendingException.ugyldigInnsending(
                        "Datoen testverdi er ugyldig",
                        IllegalArgumentException("Underliggende parserfeil"),
                    )
                }
            every { beregningService.beregn(any()) } returns
                Beregningsresultat.UgyldigOppdrag(
                    Oppdragstidslinjeresultat.Ugyldig(
                        feil = IllegalArgumentException("Feil på oppdrag nummer 1", ugyldigInnsending),
                        type = Oppdragsfeil.UGYLDIG_XML,
                        innsending = 2,
                    ),
                )

            testApplication {
                application {
                    beregningTestModule(beregningService)
                }

                val respons =
                    client.post("$API_V1/beregn") {
                        contentType(ContentType.Application.Json)
                        setBody("""{"xml":["<oppdrag/>","<ugyldig/>"]}""")
                    }

                respons.status shouldBe HttpStatusCode.BadRequest
                respons.contentType()?.withoutParameters() shouldBe ContentType("application", "problem+json")
                val problem = KotlinxJson.parseToJsonElement(respons.bodyAsText())
                problem shouldBe
                    buildJsonObject {
                        put("title", "Ugyldig forespørsel")
                        put("status", 400)
                        put("detail", "Feil på oppdrag nummer 1\n\tDatoen testverdi er ugyldig")
                    }
            }
        }

        test("blanding av utbetaling og simulering gir Problem Details med 409") {
            every { beregningService.beregn(any()) } returns
                Beregningsresultat.UgyldigOppdrag(
                    Oppdragstidslinjeresultat.Ugyldig(
                        feil = IllegalArgumentException("Det er sendt inn aksjonskoder på tvers av utbetaling og simulering!"),
                        type = Oppdragsfeil.BLANDET_UTBETALING_OG_SIMULERING,
                        innsending = 2,
                    ),
                )

            testApplication {
                application {
                    beregningTestModule(beregningService)
                }

                val respons =
                    client.post("$API_V1/beregn") {
                        contentType(ContentType.Application.Json)
                        setBody("""{"xml":["<oppdrag/>","<oppdrag/>"]}""")
                    }

                respons.status shouldBe HttpStatusCode.Conflict
                respons.contentType()?.withoutParameters() shouldBe ContentType("application", "problem+json")
                val problem = KotlinxJson.parseToJsonElement(respons.bodyAsText())
                problem shouldBe
                    buildJsonObject {
                        put("title", "Konflikt")
                        put("status", 409)
                        put("detail", "Det er sendt inn aksjonskoder på tvers av utbetaling og simulering!")
                    }
            }
        }
    })

private fun Application.beregningTestModule(beregningService: BeregningService) {
    installContentNegotiation()
    installProblemDetails()
    routing {
        beregningApi(beregningService)
    }
}
