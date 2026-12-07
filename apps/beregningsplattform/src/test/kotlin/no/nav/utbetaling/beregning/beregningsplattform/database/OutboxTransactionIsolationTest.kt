package no.nav.utbetaling.beregning.beregningsplattform.database

import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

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
import org.testcontainers.containers.PostgreSQLContainer

import no.nav.utbetaling.beregning.beregningsplattform.TransactionProvider

class OutboxTransactionIsolationTest :
    FunSpec({
        val postgres = PostgreSQLContainer<Nothing>("postgres:18-alpine")
        val remoteService = WireMockServer(wireMockConfig().dynamicPort())
        lateinit var dataSource: HikariDataSource
        lateinit var provider: TransactionProvider
        lateinit var httpClient: HttpClient
        val requestGate = AtomicReference<OutboxRequestGate?>()

        beforeSpec {
            postgres.start()
            dataSource = Jdbc.initialize(JdbcConfig(postgres.jdbcUrl, postgres.username, postgres.password))
            provider = TransactionProvider(dataSource)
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

        test("sekvensielle outbox-arbeidere bruker hver sin transaksjon og fullfører hver sin rad") {
            val first = processNextOutboxRow(provider, dataSource, httpClient, remoteService.baseUrl(), "A")
            val second = processNextOutboxRow(provider, dataSource, httpClient, remoteService.baseUrl(), "B")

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

        test("outbox-arbeider må ikke låne en annen arbeidsenhets transaksjon mens HTTP-kallet suspenderer") {
            val gate = OutboxRequestGate()
            requestGate.set(gate)

            val (first, second) =
                Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { dispatcher ->
                    withContext(dispatcher) {
                        runBlocking {
                            val secondWorker =
                                async {
                                    gate.firstRequestReceived.await()
                                    try {
                                        processNextOutboxRow(provider, dataSource, httpClient, remoteService.baseUrl(), "B")
                                    } finally {
                                        gate.releaseFirstResponse.countDown()
                                    }
                                }
                            val firstWorker =
                                processNextOutboxRow(provider, dataSource, httpClient, remoteService.baseUrl(), "A")
                            firstWorker to secondWorker.await()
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
    })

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

private suspend fun processNextOutboxRow(
    provider: TransactionProvider,
    dataSource: HikariDataSource,
    httpClient: HttpClient,
    remoteUrl: String,
    worker: String,
): OutboxWorkResult {
    val result =
        provider.suspendTransaction {
            val inheritedUnitOfWorkId =
                createQuery("SELECT COALESCE(current_setting('test.outbox_unit_of_work', true), '')")
                    .mapTo(String::class.java)
                    .one()
                    .takeIf { it.isNotEmpty() }
            val unitOfWorkId =
                createQuery(
                    "SELECT id FROM coroutine_outbox WHERE NOT completed ORDER BY id LIMIT 1 FOR UPDATE SKIP LOCKED",
                ).mapTo(Int::class.java).one()
            if (inheritedUnitOfWorkId == null) {
                createQuery("SELECT set_config('test.outbox_unit_of_work', :id, true)")
                    .bind("id", unitOfWorkId.toString())
                    .mapTo(String::class.java)
                    .one()
            }
            val transactionId = createQuery("SELECT txid_current()").mapTo(Long::class.java).one()

            httpClient.post("$remoteUrl/units/$unitOfWorkId") {
                header("X-Outbox-Worker", worker)
            }.status shouldBe HttpStatusCode.OK
            createUpdate("UPDATE coroutine_outbox SET completed = TRUE WHERE id = :id")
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
