package apps.beregningsplattform.skattekortmottak

import java.io.IOException

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

import apps.beregningsplattform.skattekortmottak.TestUtil.SYNTETISK_PERSONIDENT
import apps.beregningsplattform.skattekortmottak.TestUtil.readFromResource
import apps.beregningsplattform.skattekortmottak.intern.SkattekortBestillingRequest
import apps.beregningsplattform.skattekortmottak.intern.SkattekortService
import apps.beregningsplattform.skattekortmottak.intern.SkattekortUtilgjengeligException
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
import io.ktor.server.application.install
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.routing.routing
import io.ktor.server.testing.testApplication
import io.mockk.Runs
import io.mockk.clearMocks
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.verify
import libs.kotlinx.KotlinxJson

internal class SkattekortApiTest :
    FunSpec({
        val skattekortService = mockk<SkattekortService>()

        beforeEach {
            clearMocks(skattekortService)
        }

        test("bestilling av skattekort gir 202 og sender bestillingen videre til servicen") {
            val skattebestillingRequest = SkattekortBestillingRequest(personIdent = SYNTETISK_PERSONIDENT, aar = 2026)
            coEvery { skattekortService.bestillSkattekort(skattebestillingRequest) } just Runs

            testApplication {
                application {
                    skattekortTestModule(skattekortService)
                }

                val respons =
                    client.post("$SKATTEKORT_API_PATH/bestill-skattekort") {
                        contentType(ContentType.Application.Json)
                        setBody(KotlinxJson.encodeToString(skattebestillingRequest))
                    }

                respons.status shouldBe HttpStatusCode.Accepted
                respons.bodyAsText() shouldBe ""
            }

            coVerify(exactly = 1) { skattekortService.bestillSkattekort(skattebestillingRequest) }
        }

        test("mottak av skattekort gir 200 og sender skattekortet videre til servicen") {
            every { skattekortService.behandleSkattekortBestilling(any()) } just Runs

            testApplication {
                application {
                    skattekortTestModule(skattekortService)
                }

                val respons =
                    client.post("$SKATTEKORT_API_PATH/motta-skattekort-bestilling") {
                        contentType(ContentType.Application.Json)
                        setBody("motta-skattekort-bestilling.json".readFromResource())
                    }

                respons.status shouldBe HttpStatusCode.OK
                respons.bodyAsText() shouldBe ""
            }

            verify(exactly = 1) {
                skattekortService.behandleSkattekortBestilling(
                    withArg { skattekort ->
                        skattekort.fnr shouldBe SYNTETISK_PERSONIDENT
                        skattekort.inntektsaar shouldBe 2026
                        skattekort.identifikator shouldBe 42
                        skattekort.id shouldBe 101L
                        skattekort.tilleggsopplysningList shouldBe listOf("oppholdPaaSvalbard")
                        skattekort.forskuddstrekkList
                            .single()
                            .trekktabell
                            ?.tabellnummer shouldBe "7100"
                    },
                )
            }
        }

        test("ugyldig JSON gir Problem Details med 400 uten at servicen kalles") {
            testApplication {
                application {
                    skattekortTestModule(skattekortService)
                }

                listOf("bestill-skattekort", "motta-skattekort-bestilling").forEach { endepunkt ->
                    val respons =
                        client.post("$SKATTEKORT_API_PATH/$endepunkt") {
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
                            put("detail", "Avviste skattekort med ugyldig format eller innhold")
                        }
                }
            }

            coVerify(exactly = 0) { skattekortService.bestillSkattekort(any()) } // Bekrefter at ugyldig JSON ikke sendes til bestillingsmetoden.
            verify(exactly = 0) { skattekortService.behandleSkattekortBestilling(any()) } // Bekrefter at ugyldig JSON ikke sendes til mottaksmetoden.
        }

        test("utilgjengelig skattekorttjeneste gir Problem Details med 503") {
            val bestilling = SkattekortBestillingRequest(personIdent = SYNTETISK_PERSONIDENT, aar = 2026)
            coEvery { skattekortService.bestillSkattekort(bestilling) } throws
                SkattekortUtilgjengeligException(IOException("Intern tilkoblingsfeil"))

            testApplication {
                application {
                    skattekortTestModule(skattekortService)
                }

                val respons =
                    client.post("$SKATTEKORT_API_PATH/bestill-skattekort") {
                        contentType(ContentType.Application.Json)
                        setBody(KotlinxJson.encodeToString(bestilling))
                    }

                respons.status shouldBe HttpStatusCode.ServiceUnavailable
                respons.contentType()?.withoutParameters() shouldBe ContentType("application", "problem+json")
                val problem = KotlinxJson.parseToJsonElement(respons.bodyAsText())
                problem shouldBe
                    buildJsonObject {
                        put("title", "Tjenesten er utilgjengelig")
                        put("status", 503)
                        put("detail", "Kunne ikke kontakte skattekorttjenesten. Prøv igjen senere.")
                    }
            }
        }

        test("uventet feil gir Problem Details med 500 uten intern feilmelding") {
            every { skattekortService.behandleSkattekortBestilling(any()) } throws IllegalStateException("Intern lagringsfeil")

            testApplication {
                application {
                    skattekortTestModule(skattekortService)
                }

                val respons =
                    client.post("$SKATTEKORT_API_PATH/motta-skattekort-bestilling") {
                        contentType(ContentType.Application.Json)
                        setBody("motta-skattekort-bestilling.json".readFromResource())
                    }

                respons.status shouldBe HttpStatusCode.InternalServerError
                respons.contentType()?.withoutParameters() shouldBe ContentType("application", "problem+json")
                val problem = KotlinxJson.parseToJsonElement(respons.bodyAsText())
                problem shouldBe
                    buildJsonObject {
                        put("title", "Intern serverfeil")
                        put("status", 500)
                        put("detail", "En teknisk feil har oppstått. Ta kontakt med utviklerne")
                    }
            }
        }
    })

private fun Application.skattekortTestModule(skattekortService: SkattekortService) {
    install(ContentNegotiation) {
        json(KotlinxJson)
    }
    routing {
        skattekortApi(skattekortService)
    }
}
