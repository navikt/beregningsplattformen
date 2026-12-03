package no.nav.utbetaling.beregning.skattekort

import java.net.ServerSocket

import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldNotContain
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.routing.routing
import io.ktor.server.testing.testApplication
import libs.kotlinx.KotlinxJson

import no.nav.utbetaling.beregning.skattekort.intern.BESTILLING_JSON
import no.nav.utbetaling.beregning.skattekort.intern.SKATTEKORT_JSON
import no.nav.utbetaling.beregning.skattekort.intern.SYNTETISK_PERSONIDENT
import no.nav.utbetaling.beregning.skattekort.intern.SkattekortTestmiljoe

class SkattekortApiTest :
    FunSpec({
        lateinit var miljoe: SkattekortTestmiljoe
        beforeSpec {
            miljoe = SkattekortTestmiljoe()
            miljoe.start()
        }
        beforeEach { miljoe.nullstill() }
        afterSpec { miljoe.close() }

        test("skal returnere 202 og sende bestillingen med produksjonens JSON-oppsett") {
            testApplication {
                application { routing { skattekortApi(miljoe.service()) } }

                val respons =
                    client.post("$SKATTEKORT_API_PATH/bestill-skattekort") {
                        contentType(ContentType.Application.Json)
                        setBody(BESTILLING_JSON)
                    }

                respons.status shouldBe HttpStatusCode.Accepted
                miljoe.bestillinger shouldHaveSize 1
                KotlinxJson.parseToJsonElement(miljoe.bestillinger.single().innhold).jsonObject
                    .getValue("forsystem").jsonPrimitive.content shouldBe "BEREGNINGSPLATTFORMEN_BEREGNINGSPLATTFORM"
            }
        }

        test("skal returnere 202 for en gyldig callback uten eksterne kall") {
            testApplication {
                application { routing { skattekortApi(miljoe.service()) } }

                val respons =
                    client.post("$SKATTEKORT_API_PATH/motta-skattekort-bestilling") {
                        contentType(ContentType.Application.Json)
                        setBody(SKATTEKORT_JSON)
                    }

                respons.status shouldBe HttpStatusCode.Accepted
                miljoe.bestillinger shouldHaveSize 0
                miljoe.tokenforespoersler shouldHaveSize 0
            }
        }

        test("skal forklare at skattekorttjenesten ikke kan nås i en problemrespons med 503") {
            val port = ServerSocket(0).use { it.localPort }
            testApplication {
                application { routing { skattekortApi(miljoe.service(skattekortUrl = "http://localhost:$port")) } }

                val respons =
                    client.post("$SKATTEKORT_API_PATH/bestill-skattekort") {
                        contentType(ContentType.Application.Json)
                        setBody(BESTILLING_JSON)
                    }

                respons.status shouldBe HttpStatusCode.ServiceUnavailable
                respons.contentType()?.withoutParameters() shouldBe ContentType.parse("application/problem+json")
                val tekst = respons.bodyAsText()
                KotlinxJson.parseToJsonElement(tekst) shouldBe
                    KotlinxJson.parseToJsonElement(
                        """
                        {
                            "type": "about:blank",
                            "title": "Skattekorttjenesten er utilgjengelig",
                            "status": 503,
                            "detail": "Kunne ikke kontakte skattekorttjenesten. Prøv igjen senere."
                        }
                        """.trimIndent(),
                    )
                tekst shouldNotContain SYNTETISK_PERSONIDENT
                tekst shouldNotContain "syntetisk-token"
                tekst shouldNotContain "localhost"
                tekst shouldNotContain port.toString()
                tekst shouldNotContain "ConnectException"
            }
        }

        listOf("token", "skattekort").forEach { tjeneste ->
            test("skal ikke feilklassifisere feil fra $tjeneste som ugyldig input") {
                if (tjeneste == "token") {
                    miljoe.tokenstatus = HttpStatusCode.Unauthorized
                } else {
                    miljoe.bestillingsstatus = HttpStatusCode.ServiceUnavailable
                }
                testApplication {
                    application { routing { skattekortApi(miljoe.service()) } }

                    val respons =
                        client.post("$SKATTEKORT_API_PATH/bestill-skattekort") {
                            contentType(ContentType.Application.Json)
                            setBody(BESTILLING_JSON)
                        }

                    respons.status shouldBe HttpStatusCode.InternalServerError
                    miljoe.tokenforespoersler shouldHaveSize 1
                    miljoe.bestillinger shouldHaveSize if (tjeneste == "token") 0 else 1
                    respons.bodyAsText() shouldNotContain "syntetisk-token"
                }
            }
        }

        val ugyldigeBestillinger =
            mapOf(
                "ugyldig JSON" to "{",
                "manglende personident" to """{"aar":2026}""",
                "null som personident" to """{"personIdent":null,"aar":2026}""",
                "ugyldig personident" to BESTILLING_JSON.replace(SYNTETISK_PERSONIDENT, "syntetisk"),
                "manglende inntektsår" to """{"personIdent":"27819697588"}""",
                "ugyldig inntektsår" to BESTILLING_JSON.replace("2026", "1899"),
            )
        val ugyldigeCallbacks =
            mapOf(
                "ugyldig JSON" to "{",
                "manglende påkrevde felt" to "{}",
                "null som personident" to SKATTEKORT_JSON.replace(""""fnr":"27819697588"""", """"fnr":null"""),
                "ugyldig personident" to SKATTEKORT_JSON.replace(SYNTETISK_PERSONIDENT, "syntetisk"),
                "ugyldig inntektsår" to SKATTEKORT_JSON.replace("2026", "10000"),
                "ukjent trekkode" to SKATTEKORT_JSON.replace("loennFraNAV", "ukjent"),
                "ukjent tilleggsopplysning" to SKATTEKORT_JSON.replace("oppholdPaaSvalbard", "ukjent"),
                "ugyldig prosentsats" to SKATTEKORT_JSON.replace("25.75", "100.01"),
                "for mange desimaler" to SKATTEKORT_JSON.replace("25.75", "25.751"),
                "ugyldig dato" to SKATTEKORT_JSON.replace("2026-01-15", "ugyldig"),
                "manglende trekktype" to SKATTEKORT_JSON.replace(
                    ""","prosentkort":{"prosentSats":25.75,"antallMaanederForTrekk":10.5}""",
                    "",
                ),
            )

        mapOf(
            "bestill-skattekort" to ugyldigeBestillinger,
            "motta-skattekort-bestilling" to ugyldigeCallbacks,
        ).forEach { (endepunkt, eksempler) ->
            eksempler.forEach { (beskrivelse, innhold) ->
                test("skal returnere problemrespons med 400 for $beskrivelse i $endepunkt") {
                    testApplication {
                        application { routing { skattekortApi(miljoe.service()) } }

                        val respons =
                            client.post("$SKATTEKORT_API_PATH/$endepunkt") {
                                contentType(ContentType.Application.Json)
                                setBody(innhold)
                            }

                        respons.status shouldBe HttpStatusCode.BadRequest
                        respons.contentType()?.withoutParameters() shouldBe ContentType.parse("application/problem+json")
                        val tekst = respons.bodyAsText()
                        KotlinxJson.parseToJsonElement(tekst).jsonObject.getValue("status").jsonPrimitive.content shouldBe "400"
                        tekst shouldNotContain SYNTETISK_PERSONIDENT
                        tekst shouldNotContain "syntetisk-token"
                        miljoe.bestillinger shouldHaveSize 0
                        miljoe.tokenforespoersler shouldHaveSize 0
                    }
                }
            }
        }
    })
