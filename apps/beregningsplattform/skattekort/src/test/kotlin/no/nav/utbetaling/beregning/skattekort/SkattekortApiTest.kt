package no.nav.utbetaling.beregning.skattekort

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
import io.mockk.slot
import io.mockk.verify
import libs.kotlinx.KotlinxJson

import no.nav.utbetaling.beregning.skattekort.TestUtil.SYNTETISK_PERSONIDENT
import no.nav.utbetaling.beregning.skattekort.TestUtil.readFromResource
import no.nav.utbetaling.beregning.skattekort.intern.SkattekortBestillingRequest
import no.nav.utbetaling.beregning.skattekort.intern.SkattekortBestillingResponse
import no.nav.utbetaling.beregning.skattekort.intern.SkattekortService

internal class SkattekortApiTest :
    FunSpec({
        val skattekortService = mockk<SkattekortService>()

        beforeEach {
            clearMocks(skattekortService)
        }

        test("bestilling av skattekort gir 202 og sender bestillingen videre til servicen") {
            val skattekortBestillingRequest = slot<SkattekortBestillingRequest>()
            coEvery { skattekortService.bestillSkattekort(capture(skattekortBestillingRequest)) } just Runs

            testApplication {
                application {
                    skattekortTestModule(skattekortService)
                }

                val respons =
                    client.post("$SKATTEKORT_API_PATH/bestill-skattekort") {
                        contentType(ContentType.Application.Json)
                        setBody("bestill-skattekort.json".readFromResource())
                    }

                respons.status shouldBe HttpStatusCode.Accepted
                respons.bodyAsText() shouldBe ""
                coVerify(exactly = 1) { skattekortService.bestillSkattekort(any()) } // Bekrefter at endepunktet kaller servicen nøyaktig én gang.
            }

            skattekortBestillingRequest.captured.personIdent shouldBe SYNTETISK_PERSONIDENT
            skattekortBestillingRequest.captured.aar shouldBe 2026
        }

        test("mottak av skattekort gir 200 og sender skattekortet videre til servicen") {
            val skattekort = slot<SkattekortBestillingResponse>()
            every { skattekortService.behandleSkattekortBestilling(capture(skattekort)) } just Runs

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
                verify(exactly = 1) { skattekortService.behandleSkattekortBestilling(any()) } // Bekrefter at endepunktet kaller servicen nøyaktig én gang.
            }

            skattekort.captured.fnr shouldBe SYNTETISK_PERSONIDENT
            skattekort.captured.inntektsaar shouldBe 2026
        }

        test("ugyldig JSON gir 400 uten at servicen kalles") {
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
                }
            }

            coVerify(exactly = 0) { skattekortService.bestillSkattekort(any()) } // Bekrefter at ugyldig JSON ikke sendes til bestillingsmetoden.
            verify(exactly = 0) { skattekortService.behandleSkattekortBestilling(any()) } // Bekrefter at ugyldig JSON ikke sendes til mottaksmetoden.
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
