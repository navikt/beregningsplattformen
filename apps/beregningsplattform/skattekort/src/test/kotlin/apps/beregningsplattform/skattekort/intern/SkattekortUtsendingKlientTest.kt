package apps.beregningsplattform.skattekort.intern

import java.io.IOException
import java.net.InetSocketAddress
import java.net.URI
import java.security.cert.CertificateException

import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

import apps.beregningsplattform.skattekort.TestUtil.SYNTETISK_PERSONIDENT
import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.sun.net.httpserver.HttpServer
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandler
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.plugins.HttpRequestRetry
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.cio.ParserException
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import libs.kotlinx.KotlinxJson
import libs.tokenclient.AzureTokenClientConfig
import org.slf4j.LoggerFactory

@OptIn(ExperimentalCoroutinesApi::class)
internal class SkattekortUtsendingKlientTest :
    FunSpec({
        test("arbeideren henter maskintoken og sender bestillingen som JSON med POST") {
            runTest {
                var kall = 0
                medKlient(handler = { request ->
                    kall++
                    request.method shouldBe HttpMethod.Post
                    when (request.url.host) {
                        "entra.test" -> {
                            request.url.encodedPath shouldBe "/token"
                            val body = request.body.toByteArray().decodeToString()
                            body.contains("grant_type=client_credentials") shouldBe true
                            body.contains("scope=api%3A%2F%2Fskattekort%2F.default") shouldBe true
                            respond(token, headers = jsonHeaders)
                        }

                        else -> {
                            request.url.toString() shouldBe "https://skattekort.test/api/v1/skattekort/bestille"
                            request.headers[HttpHeaders.Authorization] shouldBe "Bearer syntetisk-token"
                            request.body.contentType.toString() shouldBe "application/json"
                            val body = KotlinxJson.parseToJsonElement(request.body.toByteArray().decodeToString()).jsonObject
                            body["personIdent"]?.jsonPrimitive?.content shouldBe SYNTETISK_PERSONIDENT
                            body["aar"]?.jsonPrimitive?.content shouldBe "2026"
                            body["forsystem"]?.jsonPrimitive?.content shouldBe "BEREGNINGSPLATTFORMEN_BEREGNINGSPLATTFORM"
                            respond("", HttpStatusCode.NoContent)
                        }
                    }
                }) { klient ->
                    klient.sendUtenLogging(bestilling) shouldBe SkattekortSenderesultat.SENDT
                }
                kall shouldBe 2
            }
        }

        test("klassifiserer tilganger, kapasitetsfeil, serverfeil og vanlige avvisninger") {
            runTest {
                val utfall =
                    mapOf(
                        200 to SkattekortSenderesultat.SENDT,
                        202 to SkattekortSenderesultat.SENDT,
                        302 to SkattekortSenderesultat.HTTP_AVVIST,
                        400 to SkattekortSenderesultat.HTTP_AVVIST,
                        401 to SkattekortSenderesultat.HTTP_TILGANGSFEIL,
                        403 to SkattekortSenderesultat.HTTP_TILGANGSFEIL,
                        422 to SkattekortSenderesultat.HTTP_AVVIST,
                        429 to SkattekortSenderesultat.HTTP_BEGRENSNING,
                        500 to SkattekortSenderesultat.HTTP_SERVERFEIL,
                        599 to SkattekortSenderesultat.HTTP_SERVERFEIL,
                    )
                for ((status, forventet) in utfall) {
                    medKlient(handler = { request ->
                        if (request.url.host == "entra.test") {
                            respond(token, headers = jsonHeaders)
                        } else {
                            respond("", HttpStatusCode.fromValue(status))
                        }
                    }) { it.sendUtenLogging(bestilling) shouldBe forventet }
                }
            }
        }

        test("tokenfeil stopper bestillingen før POST og transportfeil klassifiseres separat") {
            runTest {
                for (status in listOf(HttpStatusCode.Unauthorized, HttpStatusCode.ServiceUnavailable)) {
                    medKlient(handler = { request ->
                        request.url.host shouldBe "entra.test"
                        respond("", status)
                    }) { it.sendUtenLogging(bestilling) shouldBe SkattekortSenderesultat.TOKENFEIL }
                }
                medKlient(handler = { request ->
                    if (request.url.host == "entra.test") {
                        respond(token, headers = jsonHeaders)
                    } else {
                        throw IOException("syntetisk transportfeil")
                    }
                }) { it.sendUtenLogging(bestilling) shouldBe SkattekortSenderesultat.TRANSPORTFEIL }
            }
        }

        test("sertifikatfeil under POST klassifiseres som transportfeil") {
            runTest {
                medKlient(handler = { request ->
                    if (request.url.host == "entra.test") {
                        respond(token, headers = jsonHeaders)
                    } else {
                        throw CertificateException("syntetisk sertifikatfeil")
                    }
                }) { it.sendUtenLogging(bestilling) shouldBe SkattekortSenderesultat.TRANSPORTFEIL }
            }
        }

        listOf(
            "protokollfeil" to ParserException("syntetisk protokollfeil"),
            "ugyldig statuskode fra CIO" to
                NumberFormatException("syntetisk statuskodefeil").apply {
                    stackTrace = arrayOf(StackTraceElement("io.ktor.http.cio.HttpParserKt", "parseStatusCode", "HttpParser.kt", 1))
                },
        ).forEach { (tilfelle, feil) ->
            test("$tilfelle under POST utsetter bestillingen uten å stoppe neste bestilling") {
                runTest {
                    val ko = Testkoe(2)
                    val hendelser = mutableListOf<SkattekortUtsendingshendelse>()
                    var postforsoek = 0
                    medKlient(handler = { request ->
                        if (request.url.host == "entra.test") {
                            respond(token, headers = jsonHeaders)
                        } else if (++postforsoek == 1) {
                            throw feil
                        } else {
                            ko.utsatte shouldBe 1
                            respond("", HttpStatusCode.NoContent)
                        }
                    }) { klient ->
                        val arbeider = SkattekortUtsending(ko, klient::sendUtenLogging, { hendelser.add(it) }, testScheduler.timeSource)
                        arbeider.toem()
                        hendelser shouldBe
                            listOf(
                                SkattekortUtsendingshendelse.Forsoek(SkattekortSenderesultat.TRANSPORTFEIL),
                                SkattekortUtsendingshendelse.Forsoek(SkattekortSenderesultat.SENDT),
                            )
                        ko.sendte shouldBe 1
                    }
                }
            }
        }

        test("CIO-feil ved maksimal lengde på svarhodet fra bestillingen blir transportfeil") {
            medCioKlient("/api/v1/skattekort/bestille") {
                it.sendUtenLogging(bestilling) shouldBe SkattekortSenderesultat.TRANSPORTFEIL
            }
        }

        test("CIO-feil ved maksimal lengde på svarhodet fra Entra blir tokenfeil") {
            medCioKlient("/token") {
                it.sendUtenLogging(bestilling) shouldBe SkattekortSenderesultat.TOKENFEIL
            }
        }

        test("en uventet tilstandsfeil med samme melding slipper gjennom") {
            runTest {
                val feil = IllegalStateException("Header line length limit exceeded")
                medKlient(handler = { request ->
                    if (request.url.host == "entra.test") {
                        respond(token, headers = jsonHeaders)
                    } else {
                        throw feil
                    }
                }) {
                    shouldThrow<IllegalStateException> { it.sendUtenLogging(bestilling) }.message shouldBe feil.message
                }
            }
        }

        test("en tallformatfeil utenfor CIO-parseren slipper gjennom") {
            runTest {
                val feil = NumberFormatException("syntetisk statuskodefeil")
                medKlient(handler = { request ->
                    if (request.url.host == "entra.test") {
                        respond(token, headers = jsonHeaders)
                    } else {
                        throw feil
                    }
                }) {
                    shouldThrow<NumberFormatException> { it.sendUtenLogging(bestilling) }.message shouldBe feil.message
                }
            }
        }

        test("Entra-feil og ordinære HTTP-omforsøk logger ikke") {
            runTest {
                val logger = LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME) as Logger
                val appender = ListAppender<ILoggingEvent>().apply { start() }
                logger.addAppender(appender)
                try {
                    medKlient(handler = { respond("syntetisk respons", HttpStatusCode.ServiceUnavailable) }) {
                        it.sendUtenLogging(bestilling) shouldBe SkattekortSenderesultat.TOKENFEIL
                    }
                    var postforsoek = 0
                    medKlient(
                        retry = true,
                        handler = { request ->
                            if (request.url.host == "entra.test") {
                                respond(token, headers = jsonHeaders)
                            } else {
                                val status = if (++postforsoek == 1) HttpStatusCode.ServiceUnavailable else HttpStatusCode.BadRequest
                                respond("syntetisk respons", status)
                            }
                        },
                    ) {
                        it.sendUtenLogging(bestilling) shouldBe SkattekortSenderesultat.HTTP_AVVIST
                        postforsoek shouldBe 2
                    }
                    appender.list.filter { it.level.isGreaterOrEqual(Level.INFO) }.map { it.formattedMessage } shouldBe emptyList<String>()
                } finally {
                    logger.detachAppender(appender)
                    appender.stop()
                }
            }
        }

        test("frist på tretti sekunder inkluderer token, POST og internt HTTP-forsøk") {
            runTest {
                var postforsoek = 0
                medKlient(
                    retry = true,
                    handler = { request ->
                        if (request.url.host == "entra.test") {
                            delay(10.seconds)
                            respond(token, headers = jsonHeaders)
                        } else {
                            postforsoek++
                            delay(12.seconds)
                            respond("", HttpStatusCode.ServiceUnavailable)
                        }
                    },
                ) {
                    it.sendUtenLogging(bestilling) shouldBe SkattekortSenderesultat.TIDSAVBRUDD
                    testScheduler.currentTime shouldBe 30_000L
                    postforsoek shouldBe 2
                }
            }
        }

        test("nedstenging under token eller POST gir ikke et sendefall") {
            runTest {
                for (ventPaa in listOf("entra.test", "skattekort.test")) {
                    var startet = false
                    medKlient(handler = { request ->
                        if (request.url.host == ventPaa) {
                            startet = true
                            awaitCancellation()
                        }
                        respond(token, headers = jsonHeaders)
                    }) { klient ->
                        var utfall: SkattekortSenderesultat? = null
                        val jobb = launch { utfall = klient.sendUtenLogging(bestilling) }
                        runCurrent()
                        startet shouldBe true
                        jobb.cancelAndJoin()
                        utfall shouldBe null
                    }
                }
            }
        }
    })

private val bestilling = SkattekortBestillingRequest(personIdent = SYNTETISK_PERSONIDENT, aar = 2026)
private val token = """{"expires_in":3600,"access_token":"syntetisk-token"}"""
private val jsonHeaders = headersOf(HttpHeaders.ContentType, "application/json")

private suspend fun medCioKlient(
    feilPaa: String,
    test: suspend (SkattekortKlient) -> Unit,
) {
    val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    server.createContext("/") { exchange ->
        exchange.use {
            exchange.requestBody.readAllBytes()
            val sti = exchange.requestURI.path
            if (sti == feilPaa) {
                // Ktor 3.6.2: exactly 8192 bytes, including "X-Test: ", before CRLF.
                exchange.responseHeaders.add("X-Test", "x".repeat(8192 - "X-Test: ".length))
            }
            if (sti == "/token") {
                val body = token.toByteArray()
                exchange.responseHeaders.add("Content-Type", "application/json")
                exchange.sendResponseHeaders(200, body.size.toLong())
                exchange.responseBody.write(body)
            } else {
                exchange.sendResponseHeaders(204, -1)
            }
        }
    }
    server.start()
    try {
        val url = "http://127.0.0.1:${server.address.port}"
        HttpClient(CIO) {
            followRedirects = false
            install(ContentNegotiation) { json(KotlinxJson) }
        }.use { httpKlient ->
            test(
                SkattekortKlient.forUtsending(
                    url,
                    "api://skattekort/.default",
                    AzureTokenClientConfig(URI("$url/token").toURL(), "syntetisk-klient", "syntetisk-hemmelighet"),
                    httpKlient,
                ),
            )
        }
    } finally {
        server.stop(0)
    }
}

private suspend fun TestScope.medKlient(
    retry: Boolean = false,
    handler: MockRequestHandler,
    test: suspend (SkattekortKlient) -> Unit,
) {
    val dispatcher = StandardTestDispatcher(testScheduler)
    MockEngine
        .create {
            this.dispatcher = dispatcher
            addHandler(handler)
        }.use { engine ->
            HttpClient(engine) {
                expectSuccess = true
                followRedirects = false
                install(ContentNegotiation) { json(KotlinxJson) }
                if (retry) {
                    install(HttpRequestRetry) {
                        retryOnServerErrors(maxRetries = 1)
                        delayMillis { 1_000L }
                    }
                }
            }.use { httpKlient ->
                test(
                    SkattekortKlient.forUtsending(
                        "https://skattekort.test",
                        "api://skattekort/.default",
                        AzureTokenClientConfig(URI("https://entra.test/token").toURL(), "syntetisk-klient", "syntetisk-hemmelighet"),
                        httpKlient,
                    ),
                )
            }
        }
}
