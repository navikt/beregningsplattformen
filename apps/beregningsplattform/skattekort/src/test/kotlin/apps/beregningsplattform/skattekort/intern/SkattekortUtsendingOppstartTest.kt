package apps.beregningsplattform.skattekort.intern

import java.net.InetSocketAddress
import java.net.URI
import java.sql.Connection
import java.sql.SQLException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

import apps.beregningsplattform.skattekort.SkattekortMottak
import apps.beregningsplattform.skattekort.TestUtil.SYNTETISK_PERSONIDENT
import com.sun.net.httpserver.HttpServer
import com.zaxxer.hikari.HikariDataSource
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import io.mockk.every
import io.mockk.mockk
import libs.kotlinx.KotlinxJson
import libs.tokenclient.AzureTokenClient
import libs.tokenclient.AzureTokenClientConfig
import org.jdbi.v3.core.Jdbi
import org.slf4j.helpers.NOPLogger

internal class SkattekortUtsendingOppstartTest :
    FunSpec({
        test("utsending er deaktivert uten eksplisitt aktivering") {
            val registry = SimpleMeterRegistry()
            HikariDataSource().use { dataSource ->
                medSkattekort("http://127.0.0.1:1") { skattekort ->
                    skattekort.startUtsending(dataSource, registry, tokenConfig("http://127.0.0.1:1"))
                    registry.meters.isEmpty() shouldBe true
                    dataSource.hikariPoolMXBean shouldBe null
                }
            }
        }

        test("måler HTTP-omforsøk for både token og bestilling som ett sendeforsøk i køen") {
            val tokenkall = AtomicInteger()
            val bestillingskall = AtomicInteger()
            val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
            server.createContext("/token") { exchange ->
                exchange.use {
                    exchange.requestBody.readAllBytes()
                    if (tokenkall.incrementAndGet() == 1) {
                        exchange.sendResponseHeaders(503, -1)
                    } else {
                        val token = """{"expires_in":3600,"access_token":"syntetisk-token"}""".toByteArray()
                        exchange.responseHeaders.add("Content-Type", "application/json")
                        exchange.sendResponseHeaders(200, token.size.toLong())
                        exchange.responseBody.write(token)
                    }
                }
            }
            server.createContext("/api/v1/skattekort/bestille") { exchange ->
                exchange.use {
                    exchange.requestBody.readAllBytes()
                    exchange.sendResponseHeaders(if (bestillingskall.incrementAndGet() == 1) 503 else 204, -1)
                }
            }
            server.start()
            try {
                val url = "http://127.0.0.1:${server.address.port}"
                val registry = SimpleMeterRegistry()
                SkattekortTestdatabase().use { database ->
                    medSkattekort(url, aktivert = true, migrate = { _, _ ->
                        database.migrer()
                        database.jdbi.useHandle<Exception> {
                            it.execute(
                                "INSERT INTO skattekort.bestilling (personident, inntektsaar, tidspkt_reg) VALUES (?, 2026, now())",
                                SYNTETISK_PERSONIDENT,
                            )
                        }
                    }) { skattekort ->
                        skattekort.startUtsending(database.dataSource, registry, tokenConfig(url))
                        withTimeout(10_000) {
                            while (registry.antallSendt() == 0.0) delay(25)
                        }
                        tokenkall.get() shouldBe 2
                        bestillingskall.get() shouldBe 2
                        registry.find("skattekort.utsending.forsok").counters().sumOf { it.count() } shouldBe 1.0
                        val omforsøk = registry.find("skattekort.utsending.http.omforsok").counters()
                        omforsøk.map { it.count() } shouldBe listOf(2.0)
                        omforsøk.single().id.tags shouldBe emptyList()
                    }
                }
            } finally {
                server.stop(0)
            }
        }

        test("kømålingen setter lokale tidsgrenser og gjenoppretter nettverksgrensen ved SQL-feil") {
            val connection = mockk<Connection>(relaxed = true)
            var networkTimeout = 12_000
            every { connection.networkTimeout } answers { networkTimeout }
            every { connection.setNetworkTimeout(any<Executor>(), any()) } answers { networkTimeout = secondArg() }
            every { connection.autoCommit } returns true
            val tidsgrenser = mutableListOf<Int>()
            every { connection.prepareStatement(any<String>(), any<Int>(), any<Int>()) } answers {
                if (firstArg<String>().startsWith("SET LOCAL statement_timeout")) tidsgrenser.add(networkTimeout)
                throw SQLException("Syntetisk databasefeil")
            }
            val hendelser = mutableListOf<SkattekortUtsendingshendelse>()
            val utsending = SkattekortUtsending(Jdbi.create { connection }, mockk(), hendelser::add)

            utsending.koestatus() shouldBe null

            tidsgrenser shouldBe listOf(5_000)
            networkTimeout shouldBe 12_000
            hendelser shouldBe listOf(SkattekortUtsendingshendelse.Databasefeil(Databaseoperasjon.KØSTATUS))
        }

        test("låst kø gir tidsavbrudd både ved plukk og ved måling av køstatus") {
            val registry = SimpleMeterRegistry()
            SkattekortTestdatabase {
                maximumPoolSize = 3
                connectionTimeout = 2_000
            }.use { database ->
                val dataSource = database.dataSource
                val jdbi = database.jdbi
                medSkattekort("http://127.0.0.1:1", aktivert = true, migrate = { _, _ ->
                    database.migrer()
                }) { skattekort ->
                    jdbi.open().use { lås ->
                        lås.begin()
                        lås.execute("LOCK TABLE skattekort.bestilling IN ACCESS EXCLUSIVE MODE")
                        skattekort.startUtsending(dataSource, registry, tokenConfig("http://127.0.0.1:1"))
                        withTimeout(7_000) {
                            while (
                                listOf("plukk", "køstatus").any {
                                    registry
                                        .get("skattekort.utsending.databasefeil")
                                        .tag("operasjon", it)
                                        .counter()
                                        .count() == 0.0
                                }
                            ) {
                                delay(25)
                            }
                        }
                        skattekort.close()
                        dataSource.hikariPoolMXBean.activeConnections shouldBe 1
                        dataSource.connection.use { it.networkTimeout shouldBe lås.connection.networkTimeout }
                        lås.rollback()
                    }
                }
            }
        }

        test("en annen arbeider kan fullføre mens første venter på POST uten å holde en transaksjon") {
            val førstePost = CountDownLatch(1)
            val slippFørstePost = CountDownLatch(1)
            val executor = Executors.newFixedThreadPool(2)
            val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
            server.executor = executor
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
                    val bestilling = KotlinxJson.parseToJsonElement(exchange.requestBody.readAllBytes().decodeToString()).jsonObject
                    if (bestilling["aar"]?.jsonPrimitive?.content == "2025") {
                        førstePost.countDown()
                        if (!slippFørstePost.await(20, TimeUnit.SECONDS)) return@createContext
                    }
                    exchange.sendResponseHeaders(204, -1)
                }
            }
            server.start()
            try {
                val url = "http://127.0.0.1:${server.address.port}"
                SkattekortTestdatabase {
                    maximumPoolSize = 1
                    connectionTimeout = 2_000
                }.use { database ->
                    val dataSource = database.dataSource
                    val jdbi = database.jdbi
                    val førsteRegistry = SimpleMeterRegistry()
                    val andreRegistry = SimpleMeterRegistry()
                    medSkattekort(url, aktivert = true, migrate = { _, _ ->
                        database.migrer()
                        jdbi.useHandle<Exception> {
                            it.execute(
                                """
                                INSERT INTO skattekort.bestilling (personident, inntektsaar, tidspkt_reg)
                                VALUES (?, 2025, now() - interval '31 minutes'), (?, 2026, now())
                                """.trimIndent(),
                                SYNTETISK_PERSONIDENT,
                                SYNTETISK_PERSONIDENT,
                            )
                        }
                    }) { første ->
                        første.startUtsending(dataSource, førsteRegistry, tokenConfig(url))
                        førstePost.await(10, TimeUnit.SECONDS) shouldBe true
                        withTimeout(5_000) {
                            while (førsteRegistry.get("skattekort.utsending.ko.antall").gauge().value() != 2.0) delay(25)
                        }
                        dataSource.hikariPoolMXBean.activeConnections shouldBe 0
                        jdbi.hentÅr("lease_token IS NOT NULL") shouldBe listOf(2025)
                        val alder = førsteRegistry.get("skattekort.utsending.ko.eldste").gauge().value()
                        (alder >= 30 * 60) shouldBe true

                        medSkattekort(url, aktivert = true) { andre ->
                            andre.startUtsending(dataSource, andreRegistry, tokenConfig(url))
                            withTimeout(5_000) {
                                while (jdbi.hentÅr("sendt_tidspunkt IS NOT NULL").isEmpty()) delay(25)
                            }
                            jdbi.hentÅr("sendt_tidspunkt IS NOT NULL") shouldBe listOf(2026)
                            slippFørstePost.count shouldBe 1L
                            andreRegistry.antallSendt() shouldBe 1.0
                            første.close()
                            jdbi.hentÅr("sendt_tidspunkt IS NULL AND lease_token IS NOT NULL AND antall_forsoek = 0") shouldBe listOf(2025)
                            førsteRegistry.antallSendt() shouldBe 0.0
                        }
                    }
                }
            } finally {
                slippFørstePost.countDown()
                server.stop(0)
                executor.shutdownNow()
            }
        }
    })

private inline fun medSkattekort(
    url: String,
    aktivert: Boolean = false,
    crossinline migrate: (String, String) -> Unit = { _, _ -> },
    test: (SkattekortMottak) -> Unit,
) {
    HttpClient(MockEngine { respond("Uventet tokenkall fra REST-klienten") }).use { httpKlient ->
        SkattekortMottak(
            transaction = { error("Uventet REST-transaksjon") },
            config =
                buildMap {
                    put("SKATTEKORT_API_URL", url)
                    put("SKATTEKORT_API_SCOPE", "api://skattekort/.default")
                    if (aktivert) put("SKATTEKORT_UTSENDING_AKTIVERT", "true")
                },
            azureTokenClient = AzureTokenClient(tokenConfig(url), httpKlient, NOPLogger.NOP_LOGGER),
            migrate = { schema, location -> migrate(schema, location) },
        ).use(test)
    }
}

private fun tokenConfig(url: String) = AzureTokenClientConfig(URI("$url/token").toURL(), "syntetisk-klient", "syntetisk-hemmelighet")

private fun SimpleMeterRegistry.antallSendt(): Double = get("skattekort.utsending.forsok").tag("utfall", "sendt").counter().count()

private fun Jdbi.hentÅr(vilkår: String): List<Int> = withHandle<List<Int>, Exception> { it.createQuery("SELECT inntektsaar FROM skattekort.bestilling WHERE $vilkår").mapTo(Int::class.java).list() }
