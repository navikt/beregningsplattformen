package apps.beregningsplattform

import java.net.InetSocketAddress
import java.net.URI
import java.util.concurrent.ConcurrentLinkedQueue

import kotlin.time.Duration.Companion.seconds
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

import apps.beregningsplattform.config.Profile
import apps.beregningsplattform.database.PostgresListener
import apps.beregningsplattform.skattekort.SkattekortUtsender
import com.sun.net.httpserver.HttpServer
import io.kotest.assertions.nondeterministic.eventually
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import libs.jdbc.Jdbc
import libs.jdbc.migrate
import libs.kotlinx.KotlinxJson
import libs.tokenclient.AzureTokenClientConfig
import org.jdbi.v3.core.Jdbi

class SkattekortPlanleggingE2ETest :
    FunSpec({
        val postgres = PostgresListener()
        extensions(postgres)

        test("oppvåkning sender en lagret skattekortbestilling til sokos-skattekort og markerer den som sendt") {
            val personident = "01020304050"
            val inntektsaar = 2026
            val mottatteBestillinger = ConcurrentLinkedQueue<Triple<String, String?, String>>()
            val registry = SimpleMeterRegistry()
            val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
            server.createContext("/token") { exchange ->
                exchange.use {
                    exchange.requestBody.readAllBytes()
                    val token = """{"expires_in":3600,"access_token":"syntetisk-token"}""".toByteArray()
                    exchange.responseHeaders.add("Content-Type", "application/json")
                    exchange.sendResponseHeaders(200, token.size.toLong())
                    exchange.responseBody.write(token)
                }
            }
            server.createContext("/api/v1/skattekort/bestille") { exchange ->
                exchange.use {
                    mottatteBestillinger.add(
                        Triple(exchange.requestMethod, exchange.requestHeaders.getFirst("Authorization"), exchange.requestBody.readAllBytes().decodeToString()),
                    )
                    exchange.sendResponseHeaders(204, -1)
                }
            }
            server.start()
            try {
                val url = "http://127.0.0.1:${server.address.port}"
                val config = mapOf("SKATTEKORT_API_URL" to url, "SKATTEKORT_API_SCOPE" to "syntetisk-scope")
                val tokenConfig = AzureTokenClientConfig(URI("$url/token").toURL(), "syntetisk-klient", "syntetisk-hemmelighet")
                Jdbc.initialize(postgres.properties.toJdbcConfig()).use { dataSource ->
                    dataSource.migrate(schema = "skattekort") { locations("classpath:db/migration/skattekort") }
                    dataSource.migrate(schema = "task") { locations("classpath:no/nav/beregning/task/db/migration") }
                    val jdbi = Jdbi.create(dataSource)
                    run {
                        SkattekortUtsender(dataSource, config, registry, tokenConfig).use { utsender ->
                            Jdbc.initialize(postgres.properties.toJdbcConfig()) { schema = "task" }.use { jobbDataSource ->
                                SkattekortPlanlegging(jobbDataSource, utsender::toem).use { planlegging ->
                                    planlegging.start()
                                    jdbi.useTransaction<Exception> {
                                        it.execute(
                                            "INSERT INTO skattekort.bestilling (personident, inntektsaar, tidspkt_reg) VALUES (?, ?, now())",
                                            personident,
                                            inntektsaar,
                                        )
                                    }
                                    planlegging.signaliser()

                                    eventually(20.seconds) {
                                        jdbi.withHandle<Boolean, Exception> { handle ->
                                            handle
                                                .createQuery(
                                                    """
                                                    SELECT b.sendt_tidspunkt IS NOT NULL AND EXISTS (
                                                        SELECT 1 FROM task.jobb j
                                                        WHERE j.type = 'skattekort-utsending-oppvakning' AND j.status = 'FERDIG'
                                                    )
                                                    FROM skattekort.bestilling b
                                                    WHERE b.personident = :personident AND b.inntektsaar = :inntektsaar
                                                    """.trimIndent(),
                                                ).bind("personident", personident)
                                                .bind("inntektsaar", inntektsaar)
                                                .mapTo(Boolean::class.javaObjectType)
                                                .one()
                                        } shouldBe true
                                    }
                                }
                            }
                        }
                    }
                }
                val (metode, autorisasjon, body) = mottatteBestillinger.single()
                metode shouldBe "POST"
                autorisasjon shouldBe "Bearer syntetisk-token"
                val bestilling = KotlinxJson.parseToJsonElement(body).jsonObject
                bestilling.getValue("personIdent").jsonPrimitive.content shouldBe personident
                bestilling.getValue("aar").jsonPrimitive.content shouldBe inntektsaar.toString()
            } finally {
                server.stop(0)
                registry.close()
            }
        }

        test("utsending krever eksplisitt aktivering i dev") {
            val aktivert = mapOf("SKATTEKORT_UTSENDING_AKTIVERT" to "true")
            skattekortUtsendingAktivert(Profile.DEV, aktivert) shouldBe true
            skattekortUtsendingAktivert(Profile.DEV, emptyMap()) shouldBe false
            skattekortUtsendingAktivert(Profile.PROD, aktivert) shouldBe false
        }
    })
