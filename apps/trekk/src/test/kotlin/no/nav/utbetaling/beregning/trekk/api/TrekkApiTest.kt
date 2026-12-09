package no.nav.utbetaling.beregning.trekk.api

import java.math.BigDecimal
import java.time.LocalDate

import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.classic.spi.IThrowableProxy
import ch.qos.logback.core.read.ListAppender
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import libs.kotlinx.KotlinxJson
import org.slf4j.LoggerFactory

import no.nav.security.mock.oauth2.MockOAuth2Server
import no.nav.security.mock.oauth2.withMockOAuth2Server
import no.nav.utbetaling.beregning.trekk.TrekkService
import no.nav.utbetaling.beregning.trekk.config.ApplicationState
import no.nav.utbetaling.beregning.trekk.config.PropertiesConfig.AzureAdProperties
import no.nav.utbetaling.beregning.trekk.config.routingConfig
import no.nav.utbetaling.beregning.trekk.config.securityConfig
import no.nav.utbetaling.beregning.trekk.config.trekkApiConfig

private const val ENDPOINT = "/api/trekkvedtak/v1"
private const val CLIENT_ID = "trekk-api-test"
private const val FODSELSNUMMER = "01019012345"
private const val GYLDIG_REQUEST = """{"fodselsnummer":"01019012345"}"""

internal class TrekkApiTest :
    FunSpec({
        test("godkjent app-token med rolle gir meg en respons") {
            withMockOAuth2Server {
                val service = mockk<TrekkService>()
                every { service.hentTrekkForBruker(FODSELSNUMMER) } returns listOf(testVedtak())
                val token =
                    issueToken(
                        issuerId = "default",
                        audience = CLIENT_ID,
                        claims = mapOf("idtyp" to "app", "roles" to listOf("trekk:read")),
                    ).serialize()

                setupTestApplication(wellKnownUrl("default").toString(), service) {
                    val response = postOppslag(token)

                    response.status shouldBe HttpStatusCode.OK
                    response.headers[HttpHeaders.CacheControl] shouldBe "no-store"
                    val vedtak =
                        KotlinxJson
                            .parseToJsonElement(response.bodyAsText())
                            .jsonArray
                            .single()
                            .jsonObject
                    vedtak.keys shouldBe
                        setOf("id", "eksternTrekkId", "trekktypeKode", "belopSaldo", "gyldigTom", "datoPriFom", "trekkperioder", "fagomraader")
                    vedtak.getValue("id").jsonPrimitive.content shouldBe "1"
                    vedtak.getValue("id").jsonPrimitive.isString shouldBe false
                    vedtak.getValue("belopSaldo").jsonPrimitive.content shouldBe "12.30"
                    vedtak.getValue("belopSaldo").jsonPrimitive.isString shouldBe false
                    vedtak.getValue("gyldigTom").jsonPrimitive.content shouldBe "2026-12-01"
                    vedtak
                        .getValue("trekkperioder")
                        .jsonArray
                        .single()
                        .jsonObject.keys shouldBe
                        setOf("datoFom", "datoTom", "sats", "satstype")
                    vedtak
                        .getValue("fagomraader")
                        .jsonArray
                        .single()
                        .jsonObject.keys shouldBe setOf("kode")
                    response.bodyAsText().contains(FODSELSNUMMER) shouldBe false
                }

                verify(exactly = 1) { service.hentTrekkForBruker(FODSELSNUMMER) }
            }
        }

        test("tomt oppslag gir tom liste") {
            withMockOAuth2Server {
                val service = mockk<TrekkService>()
                every { service.hentTrekkForBruker(FODSELSNUMMER) } returns emptyList()
                val token = appToken()

                setupTestApplication(wellKnownUrl("default").toString(), service) {
                    val response = postOppslag(token)

                    response.status shouldBe HttpStatusCode.OK
                    response.bodyAsText() shouldBe "[]"
                    response.headers[HttpHeaders.CacheControl] shouldBe "no-store"
                }
            }
        }

        test("ugyldig JSON, numerisk fnr og ugyldig fnr gir 400 før serviceoppslag uten å logge fnr eller token") {
            withMockOAuth2Server {
                val service = mockk<TrekkService>()
                val token = appToken()
                val ugyldigeBodies =
                    listOf(
                        "{",
                        """{"fodselsnummer":"$FODSELSNUMMER",]""",
                        """{"fodselsnummer":12345678901}""",
                        """{"fodselsnummer":"0101901234"}""",
                        """{"fodselsnummer":"010190123456"}""",
                        """{"fodselsnummer":"01019A12345"}""",
                        """{"fodselsnummer":"٠١٠١٩٠١٢٣٤٥"}""",
                        """{"fodselsnummer":"0101901234 "}""",
                        """{"fodselsnummer":null}""",
                    )

                setupTestApplication(wellKnownUrl("default").toString(), service) {
                    verifyNoSensitiveLogs(token) {
                        ugyldigeBodies.forEach { body ->
                            val response = postOppslag(token, body)
                            response.status shouldBe HttpStatusCode.BadRequest
                            response.headers[HttpHeaders.CacheControl] shouldBe "no-store"
                        }
                    }
                }

                verify(exactly = 0) { service.hentTrekkForBruker(any()) }
            }
        }

        test("servicefeil gir generisk 500 uten å logge fødselsnummer eller token") {
            withMockOAuth2Server {
                val service = mockk<TrekkService>()
                every { service.hentTrekkForBruker(FODSELSNUMMER) } throws IllegalStateException("SQL-feil for $FODSELSNUMMER")
                val token = appToken()

                setupTestApplication(wellKnownUrl("default").toString(), service) {
                    verifyNoSensitiveLogs(token) {
                        val response = postOppslag(token)
                        val body = response.bodyAsText()

                        response.status shouldBe HttpStatusCode.InternalServerError
                        response.headers[HttpHeaders.CacheControl] shouldBe "no-store"
                        body.contains(FODSELSNUMMER) shouldBe false
                        body shouldBe ""
                    }
                }
            }
        }

        test("interne endepunkter er tilgjengelige uten token") {
            withMockOAuth2Server {
                val service = mockk<TrekkService>()

                setupTestApplication(wellKnownUrl("default").toString(), service) {
                    client.get("/internal/isAlive").status shouldBe HttpStatusCode.OK
                    client.get("/internal/isReady").status shouldBe HttpStatusCode.OK
                    client.get("/internal/metrics").status shouldBe HttpStatusCode.OK
                }
            }
        }

        test("ikke-klar applikasjon gir 503 på readiness") {
            withMockOAuth2Server {
                val service = mockk<TrekkService>()
                val applicationState = ApplicationState(ready = false, alive = true)

                setupTestApplication(wellKnownUrl("default").toString(), service, applicationState, readynessCheck = { false }) {
                    client.get("/internal/isReady").status shouldBe HttpStatusCode.ServiceUnavailable
                }
            }
        }

        test("ikke-levende applikasjon gir 500 på aliveness") {
            withMockOAuth2Server {
                val service = mockk<TrekkService>()
                val applicationState = ApplicationState(ready = true, alive = false)

                setupTestApplication(wellKnownUrl("default").toString(), service, applicationState) {
                    client.get("/internal/isAlive").status shouldBe HttpStatusCode.InternalServerError
                }
            }
        }
    })

private fun MockOAuth2Server.appToken(): String =
    issueToken(
        issuerId = "default",
        audience = CLIENT_ID,
        claims = mapOf("idtyp" to "app", "roles" to listOf("trekk:read")),
    ).serialize()

internal fun setupTestApplication(
    wellKnownUrl: String,
    service: TrekkService,
    applicationState: ApplicationState = ApplicationState(ready = true, alive = true),
    readynessCheck: suspend () -> Boolean = { applicationState.ready },
    testblock: suspend ApplicationTestBuilder.() -> Unit,
) = testApplication {
    application {
        trekkApiConfig()
        securityConfig(AzureAdProperties(clientId = CLIENT_ID, wellKnownUrl = wellKnownUrl))
        routingConfig(service, applicationState, readynessCheck)
    }
    testblock()
}

internal suspend fun ApplicationTestBuilder.postOppslag(
    token: String?,
    body: String = GYLDIG_REQUEST,
): HttpResponse =
    client.post(ENDPOINT) {
        if (token != null) bearerAuth(token)
        contentType(ContentType.Application.Json)
        setBody(body)
    }

internal suspend fun ApplicationTestBuilder.verifyNoSensitiveLogs(
    token: String,
    block: suspend () -> Unit,
) {
    val loggers =
        listOf(
            LoggerFactory.getLogger("appLog") as Logger,
            LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME) as Logger,
            LoggerFactory.getLogger("secureLog") as Logger,
        )
    val appenders = mutableListOf<ListAppender<ILoggingEvent>>()

    try {
        loggers.forEach { logger -> appenders += capture(logger) }
        block()

        appenders.flatMap { it.list }.forEach { event ->
            val message = event.formattedMessage.orEmpty()
            message.contains(FODSELSNUMMER) shouldBe false
            message.contains(token) shouldBe false

            val throwableText = event.throwableProxy?.let { it.sensitiveText() }.orEmpty()
            throwableText.contains(FODSELSNUMMER) shouldBe false
            throwableText.contains(token) shouldBe false
        }
    } finally {
        loggers.zip(appenders).forEach { (logger, appender) ->
            logger.detachAppender(appender)
            appender.stop()
        }
    }
}

private fun capture(logger: Logger): ListAppender<ILoggingEvent> =
    object : ListAppender<ILoggingEvent>() {
        override fun append(event: ILoggingEvent) {
            event.prepareForDeferredProcessing()
            super.append(event)
        }
    }.also {
        it.start()
        logger.addAppender(it)
    }

private fun IThrowableProxy.sensitiveText(): String =
    buildString {
        append(className)
        append(message.orEmpty())
        cause?.let { append(it.sensitiveText()) }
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
