package no.nav.utbetaling.beregning.skattekort.intern

import java.net.ConnectException
import java.net.ServerSocket

import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.types.shouldBeInstanceOf
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.parseQueryString
import libs.kotlinx.KotlinxJson
import libs.log.secureLog

class SkattekortServiceTest :
    FunSpec({
        lateinit var miljoe: SkattekortTestmiljoe
        val bestilling = SkattekortBestillingRequest(SYNTETISK_PERSONIDENT, 2026)

        beforeSpec {
            miljoe = SkattekortTestmiljoe()
            miljoe.start()
        }
        beforeEach { miljoe.nullstill() }
        afterSpec { miljoe.close() }

        test("skal bestille med riktig scope, adresse, bearer-token og JSON-kontrakt") {
            miljoe.service().bestillSkattekort(bestilling)

            miljoe.tokenforespoersler shouldHaveSize 1
            val tokenparametere = parseQueryString(miljoe.tokenforespoersler.single())
            tokenparametere["scope"] shouldBe SKATTEKORT_SCOPE
            tokenparametere["grant_type"] shouldBe "client_credentials"
            val mottatt = miljoe.bestillinger.single()
            mottatt.autorisasjon shouldBe "Bearer syntetisk-token"
            ContentType.parse(requireNotNull(mottatt.innholdstype)).withoutParameters() shouldBe ContentType.Application.Json
            KotlinxJson.parseToJsonElement(mottatt.innhold) shouldBe
                KotlinxJson.parseToJsonElement(
                    """{"personIdent":"27819697588","aar":2026,"forsystem":"BEREGNINGSPLATTFORMEN_BEREGNINGSPLATTFORM"}""",
                )
        }

        test("skal fjerne avsluttende skråstrek fra tjenesteadressen") {
            miljoe.service(skattekortUrl = "${miljoe.url}/").bestillSkattekort(bestilling)

            miljoe.bestillinger shouldHaveSize 1
        }

        test("skal bevare eksplisitt forsystem i bestillingen") {
            miljoe.service().bestillSkattekort(bestilling.copy(forsystem = "SYNTETISK_FORSYSTEM"))

            KotlinxJson.parseToJsonElement(miljoe.bestillinger.single().innhold)
                .jsonObject.getValue("forsystem").jsonPrimitive.content shouldBe "SYNTETISK_FORSYSTEM"
        }

        listOf(200, 201, 202, 204).forEach { status ->
            test("skal godta vellykket HTTP-status $status fra skattekorttjenesten") {
                miljoe.bestillingsstatus = HttpStatusCode.fromValue(status)

                miljoe.service().bestillSkattekort(bestilling)

                miljoe.bestillinger shouldHaveSize 1
            }
        }

        listOf(400, 401, 429, 500, 503).forEach { status ->
            test("skal synliggjøre HTTP-status $status ved avvist bestilling") {
                miljoe.bestillingsstatus = HttpStatusCode.fromValue(status)

                val feil = shouldThrow<IllegalStateException> {
                    miljoe.service().bestillSkattekort(bestilling)
                }

                feil.message shouldContain "HTTP $status"
                miljoe.bestillinger shouldHaveSize 1
            }
        }

        listOf(400, 401, 429, 500).forEach { status ->
            test("skal stoppe før bestilling ved tokenfeil med HTTP-status $status") {
                miljoe.tokenstatus = HttpStatusCode.fromValue(status)

                val feil = shouldThrow<IllegalStateException> {
                    miljoe.service().bestillSkattekort(bestilling)
                }

                feil.message shouldBe
                    if (status in listOf(400, 401)) {
                        "Entra ID avviste tokenforespørselen: HTTP $status"
                    } else {
                        "Entra ID er utilgjengelig"
                    }
                miljoe.bestillinger shouldHaveSize 0
                miljoe.tokenforespoersler shouldHaveSize 1
            }
        }

        listOf("", "2781969758", "278196975888", "2781969758A", "\uFF12".repeat(11)).forEachIndexed { indeks, ident ->
            test("skal avvise ugyldig personident nummer $indeks før eksterne kall") {
                shouldThrow<IllegalArgumentException> {
                    miljoe.service().bestillSkattekort(bestilling.copy(personIdent = ident))
                }.message shouldBe "Personident må bestå av 11 sifre"

                miljoe.tokenforespoersler shouldHaveSize 0
                miljoe.bestillinger shouldHaveSize 0
            }
        }

        test("skal synliggjøre at tokenleverandøren ikke kan nås") {
            val port = ServerSocket(0).use { it.localPort }

            val feil = shouldThrow<IllegalStateException> {
                miljoe.service(tokenUrl = "http://localhost:$port/token").bestillSkattekort(bestilling)
            }

            feil.message shouldBe "Entra ID er utilgjengelig"
            miljoe.bestillinger shouldHaveSize 0
        }

        test("skal forklare at skattekorttjenesten ikke kan nås og bevare forbindelsesfeilen") {
            val port = ServerSocket(0).use { it.localPort }

            val feil = shouldThrow<IllegalStateException> {
                miljoe.service(skattekortUrl = "http://localhost:$port").bestillSkattekort(bestilling)
            }

            feil.message shouldBe "Kunne ikke kontakte skattekorttjenesten"
            feil.cause.shouldBeInstanceOf<ConnectException>()
            miljoe.tokenforespoersler shouldHaveSize 1
            miljoe.bestillinger shouldHaveSize 0
        }

        test("skal logge mappet skattekort fra en gyldig callback uten eksterne kall") {
            val logger = secureLog as Logger
            val tidligereNivaa = logger.level
            val appender = ListAppender<ILoggingEvent>().apply { start() }
            logger.addAppender(appender)
            try {
                logger.level = Level.INFO

                miljoe.service().processSkattekortBestilling(KotlinxJson.decodeFromString(SKATTEKORT_JSON))

                val meldinger = appender.list.map { it.formattedMessage }
                meldinger shouldHaveSize 2
                meldinger.first() shouldContain "personident=$SYNTETISK_PERSONIDENT"
                meldinger.first() shouldContain "inntektsaar=2026"
                meldinger.first() shouldContain "typeForskuddsTrekk=PROSENTKORT"
                meldinger.first() shouldContain "trekkKode=LOENN_FRA_NAV"
                meldinger.first() shouldContain "prosentsats=25.75"
                meldinger.first() shouldContain "antallMndForTrekk=10.5"
                meldinger.first() shouldContain "OPPHOLD_PAA_SVALBARD"
                meldinger.last() shouldBe "Mottok skattekort for $SYNTETISK_PERSONIDENT for år 2026 fra SKE"
                miljoe.tokenforespoersler shouldHaveSize 0
                miljoe.bestillinger shouldHaveSize 0
            } finally {
                logger.detachAppender(appender)
                appender.stop()
                logger.level = tidligereNivaa
            }
        }

        val respons = KotlinxJson.decodeFromString<SkattekortBestillingResponse>(SKATTEKORT_JSON)
        mapOf(
            "ugyldig personident" to (respons.copy(fnr = "") to "Personident må bestå av 11 sifre"),
            "for lavt inntektsår" to (respons.copy(inntektsaar = 1899) to "Ugyldig inntektsår"),
            "for høyt inntektsår" to (respons.copy(inntektsaar = 10000) to "Ugyldig inntektsår"),
        ).forEach { (beskrivelse, eksempel) ->
            test("skal avvise $beskrivelse i callback med forklarende feilmelding") {
                shouldThrow<IllegalArgumentException> {
                    miljoe.service().processSkattekortBestilling(eksempel.first)
                }.message shouldBe eksempel.second
                miljoe.tokenforespoersler shouldHaveSize 0
                miljoe.bestillinger shouldHaveSize 0
            }
        }
    })
