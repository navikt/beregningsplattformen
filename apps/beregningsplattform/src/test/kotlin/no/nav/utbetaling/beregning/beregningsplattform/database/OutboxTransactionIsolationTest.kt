package no.nav.utbetaling.beregning.beregningsplattform.database

import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext

import com.github.tomakehurst.wiremock.WireMockServer
import com.github.tomakehurst.wiremock.client.WireMock.aResponse
import com.github.tomakehurst.wiremock.client.WireMock.equalTo
import com.github.tomakehurst.wiremock.client.WireMock.post
import com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor
import com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo
import com.github.tomakehurst.wiremock.client.WireMock.urlMatching
import com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig
import com.zaxxer.hikari.HikariDataSource
import io.kotest.assertions.assertSoftly
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.http.HttpStatusCode
import libs.jdbc.Jdbc
import libs.jdbc.JdbcConfig
import org.jdbi.v3.core.Handle
import org.jdbi.v3.core.HandleScope
import org.jdbi.v3.core.Jdbi
import org.jdbi.v3.core.kotlin.KotlinPlugin
import org.jdbi.v3.core.kotlin.inCoroutineContext
import org.jdbi.v3.core.kotlin.inTransactionUnchecked
import org.testcontainers.containers.PostgreSQLContainer

class OutboxTransactionIsolationTest : FunSpec() {
    private val postgres = PostgreSQLContainer<Nothing>("postgres:18-alpine")
    private val remoteService = WireMockServer(wireMockConfig().dynamicPort())
    private lateinit var dataSource: HikariDataSource
    private lateinit var httpClient: HttpClient
    private val requestGate = AtomicReference<OutboxRequestGate?>()

    init {
        test("(threadlocal, uten samtidighet) sekvensielle outbox-arbeidere bruker hver sin transaksjon og fullfører hver sin rad") {
            val jdbi =
                Jdbi
                    .create(dataSource)
                    .installPlugin(KotlinPlugin())
                    .apply { handleScope = HandleScope.threadLocal() }
            val first = processNextOutboxRow(jdbi, dataSource, httpClient, remoteService.baseUrl(), "A")
            val second = processNextOutboxRow(jdbi, dataSource, httpClient, remoteService.baseUrl(), "B")

            first.unitOfWorkId shouldBe 1
            second.unitOfWorkId shouldBe 2
            second.transactionId shouldNotBe first.transactionId
            first.inheritedUnitOfWorkId shouldBe null
            second.inheritedUnitOfWorkId shouldBe null
            first.completionVisibleAfterReturn shouldBe true
            second.completionVisibleAfterReturn shouldBe true
            outboxCompletion(dataSource) shouldBe listOf(1 to true, 2 to true)
            remoteService.verify(postRequestedFor(urlEqualTo("/units/1")).withHeader("X-Outbox-Worker", equalTo("A")))
            remoteService.verify(postRequestedFor(urlEqualTo("/units/2")).withHeader("X-Outbox-Worker", equalTo("B")))
        }

        test("(threadlocal) outbox-arbeidere på samme tråd må ikke dele transaksjon mens HTTP-kallet suspenderer") {
            val jdbi =
                Jdbi
                    .create(dataSource)
                    .installPlugin(KotlinPlugin())
                    .apply { handleScope = HandleScope.threadLocal() }

            assertConcurrentOutboxIsolation(
                jdbi = jdbi,
                workerContext = EmptyCoroutineContext,
                httpContext = { EmptyCoroutineContext },
            )
        }

        test("(korutinescope) isolerer outbox-arbeidere på samme tråd mens HTTP-kallet suspenderer") {
            val jdbi =
                Jdbi
                    .create(dataSource)
                    .installPlugin(KotlinPlugin(enableCoroutineSupport = true))

            assertConcurrentOutboxIsolation(
                jdbi = jdbi,
                workerContext = jdbi.inCoroutineContext(),
                httpContext = { handle -> jdbi.inCoroutineContext(handle) },
            )
        }

        beforeSpec {
            postgres.start()
            dataSource = Jdbc.initialize(JdbcConfig(postgres.jdbcUrl, postgres.username, postgres.password))
            dataSource.connection.use { connection ->
                connection.createStatement().use { statement ->
                    statement.execute(
                        "CREATE TABLE coroutine_outbox (id INTEGER PRIMARY KEY, completed BOOLEAN NOT NULL DEFAULT FALSE)",
                    )
                }
            }
            remoteService.addMockServiceRequestListener { request, _ ->
                if (request.getHeader("X-Outbox-Worker") == "A") {
                    requestGate.get()?.let { gate ->
                        gate.firstRequestReceived.complete(Unit)
                        check(gate.releaseFirstResponse.await(15, TimeUnit.SECONDS)) {
                            "Worker B did not finish while worker A was awaiting its HTTP response"
                        }
                    }
                }
            }
            remoteService.start()
            httpClient =
                HttpClient(CIO) {
                    install(HttpTimeout) {
                        requestTimeoutMillis = 20_000
                    }
                }
        }

        beforeEach {
            requestGate.set(null)
            remoteService.resetAll()
            remoteService.stubFor(post(urlMatching("/units/[0-9]+")).willReturn(aResponse().withStatus(200)))
            dataSource.connection.use { connection ->
                connection.createStatement().use { statement ->
                    statement.execute("TRUNCATE TABLE coroutine_outbox")
                    statement.execute("INSERT INTO coroutine_outbox (id) VALUES (1), (2)")
                }
            }
        }

        afterSpec {
            try {
                httpClient.close()
                remoteService.stop()
            } finally {
                try {
                    dataSource.close()
                } finally {
                    postgres.stop()
                }
            }
        }
    }

    /**
     * @param workerContext Konteksten som gis til hver arbeider med async. Jdbis korutinescope gir
     * hver arbeider sitt eget scope uten et aktivt databasehåndtak, slik at arbeiderne starter hver sin
     * transaksjon selv om de kjører på samme tråd. EmptyCoroutineContext legger ikke til et slikt
     * scope, så den trådlokale konfigurasjonen kan gjenbruke den andre arbeiderens databasehåndtak.
     * Nødvendig for å gjøre test-oppsettet.
     * @param httpContext Lager konteksten til runBlocking rundt HTTP-kallet fra transaksjonens databasehåndtak.
     * Jdbis korutinescope knytter databasehåndtaket til HTTP-korutinen og setter og gjenoppretter
     * det trådlokale håndtaket når kjøringen veksler mellom korutinene. EmptyCoroutineContext legger
     * ikke til denne håndteringen. Om vi skal tillate bruk av http-klienten eller andre blokkerende
     * klienter er "runBlocking(httpContext(handle))" magien som får http-klienten til å ikke gå i
     * beina på andre transaksjoner.
     */
    private suspend fun assertConcurrentOutboxIsolation(
        jdbi: Jdbi,
        workerContext: CoroutineContext,
        httpContext: (Handle) -> CoroutineContext,
    ) {
        val gate = OutboxRequestGate()
        requestGate.set(gate)

        val (first, second) =
            Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { dispatcher ->
                withContext(dispatcher) {
                    runBlocking {
                        val secondWorker =
                            async(workerContext) {
                                gate.firstRequestReceived.await()
                                try {
                                    processNextOutboxRow(jdbi, dataSource, httpClient, remoteService.baseUrl(), "B", httpContext)
                                } finally {
                                    gate.releaseFirstResponse.countDown()
                                }
                            }
                        val firstWorker =
                            async(workerContext) {
                                processNextOutboxRow(jdbi, dataSource, httpClient, remoteService.baseUrl(), "A", httpContext)
                            }
                        firstWorker.await() to secondWorker.await()
                    }
                }
            }

        remoteService.verify(2, postRequestedFor(urlMatching("/units/[0-9]+")))
        first.threadId shouldBe second.threadId

        assertSoftly {
            withClue("Arbeiderne må hente ulike outbox-rader: A=$first, B=$second") {
                first.unitOfWorkId shouldBe 1
                second.unitOfWorkId shouldBe 2
            }
            withClue("Uavhengige arbeidere må bruke ulike PostgreSQL-transaksjoner") {
                second.transactionId shouldNotBe first.transactionId
            }
            withClue("Arbeider B må ikke arve en transaksjon merket med outbox-ID-en til arbeider A") {
                first.inheritedUnitOfWorkId shouldBe null
                second.inheritedUnitOfWorkId shouldBe null
            }
            withClue("Fullføringen til arbeider B må være committet før arbeider A fortsetter") {
                second.completionVisibleAfterReturn shouldBe true
            }
            withClue("Begge arbeidsenhetene i outbox må være fullført etter to vellykkede HTTP-kall") {
                outboxCompletion(dataSource) shouldBe listOf(1 to true, 2 to true)
            }
        }
    }
}

private class OutboxRequestGate {
    val firstRequestReceived = CompletableDeferred<Unit>()
    val releaseFirstResponse = CountDownLatch(1)
}

private data class OutboxWorkResult(
    val worker: String,
    val unitOfWorkId: Int,
    val transactionId: Long,
    val inheritedUnitOfWorkId: String?,
    val threadId: Long,
    val completionVisibleAfterReturn: Boolean,
)

private fun processNextOutboxRow(
    jdbi: Jdbi,
    dataSource: HikariDataSource,
    httpClient: HttpClient,
    remoteUrl: String,
    worker: String,
    httpContext: (Handle) -> CoroutineContext = { EmptyCoroutineContext },
): OutboxWorkResult {
    val result =
        jdbi.inTransactionUnchecked { handle ->
            val inheritedUnitOfWorkId =
                handle.createQuery("SELECT COALESCE(current_setting('test.outbox_unit_of_work', true), '')")
                    .mapTo(String::class.java)
                    .one()
                    .takeIf { it.isNotEmpty() }
            val unitOfWorkId =
                handle.createQuery(
                    "SELECT id FROM coroutine_outbox WHERE NOT completed ORDER BY id LIMIT 1 FOR UPDATE SKIP LOCKED",
                ).mapTo(Int::class.java).one()
            if (inheritedUnitOfWorkId == null) {
                handle.createQuery("SELECT set_config('test.outbox_unit_of_work', :id, true)")
                    .bind("id", unitOfWorkId.toString())
                    .mapTo(String::class.java)
                    .one()
            }
            val transactionId = handle.createQuery("SELECT txid_current()").mapTo(Long::class.java).one()

            // Broen gjenbruker den ytre hendelsesløkken, slik at HTTP-ventingen slipper til den andre korutinen på samme tråd.
            runBlocking(httpContext(handle)) {
                httpClient.post("$remoteUrl/units/$unitOfWorkId") {
                    header("X-Outbox-Worker", worker)
                }.status shouldBe HttpStatusCode.OK
            }
            handle.createUpdate("UPDATE coroutine_outbox SET completed = TRUE WHERE id = :id")
                .bind("id", unitOfWorkId)
                .execute() shouldBe 1
            OutboxWorkResult(worker, unitOfWorkId, transactionId, inheritedUnitOfWorkId, Thread.currentThread().threadId(), false)
        }
    return result.copy(completionVisibleAfterReturn = outboxCompletion(dataSource).single { it.first == result.unitOfWorkId }.second)
}

private fun outboxCompletion(dataSource: HikariDataSource): List<Pair<Int, Boolean>> =
    dataSource.connection.use { connection ->
        connection.createStatement().use { statement ->
            statement.executeQuery("SELECT id, completed FROM coroutine_outbox ORDER BY id").use { result ->
                buildList {
                    while (result.next()) {
                        add(result.getInt("id") to result.getBoolean("completed"))
                    }
                }
            }
        }
    }
