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
import javax.sql.DataSource

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

import apps.beregningsplattform.skattekort.SkattekortUtsender
import apps.beregningsplattform.skattekort.TestUtil.SYNTETISK_PERSONIDENT
import com.sun.net.httpserver.HttpServer
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import io.mockk.every
import io.mockk.mockk
import libs.kotlinx.KotlinxJson
import libs.tokenclient.AzureTokenClientConfig
import org.jdbi.v3.core.Jdbi

internal class SkattekortUtsendingOppstartTest :
    FunSpec({
        test("utsenderen registrerer og fjerner Resilience4j-metrikker") {
            val registry = SimpleMeterRegistry()
            try {
                utsender(mockk(), "http://127.0.0.1:1", registry).use {
                    registry.get("resilience4j.circuitbreaker.state").tags("name", "skattekort-utsending", "state", "closed").gauge()
                    registry
                        .get("resilience4j.circuitbreaker.not.permitted.calls")
                        .tags("name", "skattekort-utsending", "kind", "not_permitted")
                        .counter()
                }
                registry.meters.none { it.id.name.startsWith("resilience4j.circuitbreaker.") } shouldBe true
            } finally {
                registry.close()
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
                    database.migrer()
                    database.jdbi.useHandle<Exception> {
                        it.execute(
                            "INSERT INTO skattekort.bestilling (personident, inntektsaar, tidspkt_reg) VALUES (?, 2026, now())",
                            SYNTETISK_PERSONIDENT,
                        )
                    }
                    utsender(database.dataSource, url, registry).use { skattekort ->
                        withTimeout(10_000) { skattekort.toem() }
                        tokenkall.get() shouldBe 2
                        bestillingskall.get() shouldBe 2
                        registry.find("skattekort.utsending.forsok").counters().sumOf { it.count() } shouldBe 1.0
                        val omforsoek = registry.find("skattekort.utsending.http.omforsok").counters()
                        omforsoek.map { it.count() } shouldBe listOf(2.0)
                        omforsoek.single().id.tags shouldBe emptyList()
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
            hendelser shouldBe listOf(SkattekortUtsendingshendelse.Databasefeil(Databaseoperasjon.KOESTATUS))
        }

        test("låst kø gir tidsavbrudd både ved plukk og ved måling av køstatus") {
            val registry = SimpleMeterRegistry()
            SkattekortTestdatabase {
                maximumPoolSize = 3
                connectionTimeout = 2_000
            }.use { database ->
                val dataSource = database.dataSource
                val jdbi = database.jdbi
                database.migrer()
                utsender(dataSource, "http://127.0.0.1:1", registry).use { skattekort ->
                    jdbi.open().use { laas ->
                        laas.begin()
                        laas.execute("LOCK TABLE skattekort.bestilling IN ACCESS EXCLUSIVE MODE")
                        skattekort.startKoemaaling()
                        coroutineScope {
                            launch { skattekort.toem() }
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
                        }
                        skattekort.close()
                        dataSource.hikariPoolMXBean.activeConnections shouldBe 1
                        dataSource.connection.use { it.networkTimeout shouldBe laas.connection.networkTimeout }
                        laas.rollback()
                    }
                }
            }
        }

        test("en annen arbeider kan fullføre mens første venter på POST uten å holde en transaksjon") {
            val foerstePost = CountDownLatch(1)
            val slippFoerstePost = CountDownLatch(1)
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
                        foerstePost.countDown()
                        if (!slippFoerstePost.await(20, TimeUnit.SECONDS)) return@createContext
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
                    val foersteRegistry = SimpleMeterRegistry()
                    val andreRegistry = SimpleMeterRegistry()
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
                    utsender(dataSource, url, foersteRegistry).use { foerste ->
                        foerste.startKoemaaling()
                        coroutineScope {
                            val jobb = launch(Dispatchers.Default) { foerste.toem() }
                            try {
                                foerstePost.await(10, TimeUnit.SECONDS) shouldBe true
                                withTimeout(5_000) {
                                    while (foersteRegistry.get("skattekort.utsending.ko.antall").gauge().value() != 2.0) delay(25)
                                }
                                dataSource.hikariPoolMXBean.activeConnections shouldBe 0
                                jdbi.hentAar("lease_token IS NOT NULL") shouldBe listOf(2025)
                                val alder = foersteRegistry.get("skattekort.utsending.ko.eldste").gauge().value()
                                (alder >= 30 * 60) shouldBe true

                                utsender(dataSource, url, andreRegistry).use { andre ->
                                    withTimeout(5_000) { andre.toem() }
                                    jdbi.hentAar("sendt_tidspunkt IS NOT NULL") shouldBe listOf(2026)
                                    slippFoerstePost.count shouldBe 1L
                                    andreRegistry.antallSendt() shouldBe 1.0
                                }
                            } finally {
                                jobb.cancelAndJoin()
                            }
                            jdbi.hentAar("sendt_tidspunkt IS NULL AND lease_token IS NOT NULL AND antall_forsoek = 0") shouldBe listOf(2025)
                            foersteRegistry.antallSendt() shouldBe 0.0
                        }
                    }
                }
            } finally {
                slippFoerstePost.countDown()
                server.stop(0)
                executor.shutdownNow()
            }
        }
    })

private fun utsender(
    dataSource: DataSource,
    url: String,
    registry: SimpleMeterRegistry,
) = SkattekortUtsender(
    dataSource,
    mapOf("SKATTEKORT_API_URL" to url, "SKATTEKORT_API_SCOPE" to "api://skattekort/.default"),
    registry,
    AzureTokenClientConfig(URI("$url/token").toURL(), "syntetisk-klient", "syntetisk-hemmelighet"),
)

private fun SimpleMeterRegistry.antallSendt(): Double = get("skattekort.utsending.forsok").tag("utfall", "sendt").counter().count()

private fun Jdbi.hentAar(vilkaar: String): List<Int> = withHandle<List<Int>, Exception> { it.createQuery("SELECT inntektsaar FROM skattekort.bestilling WHERE $vilkaar").mapTo(Int::class.java).list() }
