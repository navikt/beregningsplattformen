package libs.jdbc

import java.util.Collections
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeSameInstanceAs
import io.ktor.client.plugins.ServerResponseException
import io.ktor.client.request.get
import io.ktor.http.HttpStatusCode
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import io.ktor.server.testing.testApplication
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield

import org.testcontainers.containers.PostgreSQLContainer

class TransactionIsolationTest :
    FunSpec({
        val postgres = PostgreSQLContainer<Nothing>("postgres:18-alpine")
        beforeSpec { postgres.start() }
        afterSpec { postgres.stop() }

        fun postgresMarkerDataSource() =
            Jdbc
                .initialize(JdbcConfig(postgres.jdbcUrl, postgres.username, postgres.password)) {
                    maximumPoolSize = 1
                    minimumIdle = 0
                }.also { source ->
                    source.connection.use { connection ->
                        connection.createStatement().use {
                            it.execute("CREATE TABLE IF NOT EXISTS marker (id INT PRIMARY KEY)")
                            it.execute("TRUNCATE marker")
                        }
                    }
                }

        test("uavhengige arbeidere på flere tråder deler verken transaksjon eller rollback-markør") {
            Jdbc.initialize(JdbcConfig(postgres.jdbcUrl, postgres.username, postgres.password)) {
                maximumPoolSize = 4
            }.use { source ->
                Executors.newFixedThreadPool(4).asCoroutineDispatcher().use { dispatcher ->
                    val transactions = JdbiTransactions(source, dispatcher)
                    val entered = AtomicInteger()
                    val ready = CompletableDeferred<Unit>()
                    val results =
                        withTimeout(15_000) {
                            coroutineScope {
                                (1..4)
                                    .map { worker ->
                                        async(dispatcher) {
                                            transactions.transaction {
                                                val handle = Transactions.currentTransaction()
                                                handle.createQuery("SELECT current_setting('test.worker', true)").mapTo(String::class.java).findOne().orElse("") shouldBe ""
                                                handle.execute("SELECT set_config('test.worker', ?, true)", "$worker")
                                                val id = handle.createQuery("SELECT txid_current()").mapTo(Long::class.java).one()
                                                if (entered.incrementAndGet() == 4) ready.complete(Unit)
                                                ready.await()
                                                yield()
                                                transactions.transaction {
                                                    Transactions.currentTransaction() shouldBeSameInstanceAs handle
                                                    handle.createQuery("SELECT current_setting('test.worker')").mapTo(String::class.java).one() shouldBe "$worker"
                                                    handle.createQuery("SELECT txid_current()").mapTo(Long::class.java).one() shouldBe id
                                                }
                                                id
                                            }
                                        }
                                    }.awaitAll()
                            }
                        }
                    results.distinct().size shouldBe 4
                    source.hikariPoolMXBean.activeConnections shouldBe 0
                }
            }
        }

        test("to arbeidere på én tråd beholder egne låser gjennom et suspenderende HTTP kall") {
            Jdbc.initialize(JdbcConfig(postgres.jdbcUrl, postgres.username, postgres.password)).use { source ->
                source.connection.use { connection ->
                    connection.createStatement().use {
                        it.execute("CREATE TABLE outbox (id INT PRIMARY KEY, owner TEXT)")
                        it.execute("INSERT INTO outbox VALUES (1, NULL), (2, NULL)")
                    }
                }
                Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { dispatcher ->
                    val transactions = JdbiTransactions(source, dispatcher)
                    val enteredHttp = CompletableDeferred<Unit>()
                    val releaseHttp = CompletableDeferred<Unit>()
                    val requests = Collections.synchronizedList(mutableListOf<String>())
                    testApplication {
                        application {
                            routing {
                                get("/{id}") {
                                    val id = call.parameters["id"]!!
                                    requests.add(id)
                                    if (id == "1") {
                                        enteredHttp.complete(Unit)
                                        releaseHttp.await()
                                    }
                                    call.respondText("ok")
                                }
                            }
                        }
                        withTimeout(15_000) {
                            coroutineScope {
                                suspend fun work(owner: String): Pair<Int, Long> =
                                    transactions.transaction {
                                        val handle = Transactions.currentTransaction()
                                        handle.createQuery("SELECT current_setting('test.worker', true)").mapTo(String::class.java).findOne().orElse("") shouldBe ""
                                        handle.execute("SELECT set_config('test.worker', ?, true)", owner)
                                        val id =
                                            handle
                                                .createQuery("SELECT id FROM outbox WHERE owner IS NULL ORDER BY id LIMIT 1 FOR UPDATE SKIP LOCKED")
                                                .mapTo(Int::class.java)
                                                .one()
                                        val txid = handle.createQuery("SELECT txid_current()").mapTo(Long::class.java).one()
                                        handle.execute("UPDATE outbox SET owner = ? WHERE id = ?", owner, id)
                                        client.get("/$id").status shouldBe HttpStatusCode.OK
                                        transactions.transaction {
                                            Transactions.currentTransaction() shouldBeSameInstanceAs handle
                                            handle.createQuery("SELECT current_setting('test.worker')").mapTo(String::class.java).one() shouldBe owner
                                            handle.createQuery("SELECT txid_current()").mapTo(Long::class.java).one() shouldBe txid
                                        }
                                        id to txid
                                    }

                                val a = async(dispatcher) { work("A") }
                                enteredHttp.await()
                                try {
                                    val b = async(dispatcher) { work("B") }.await()
                                    b.first shouldBe 2
                                    source.connection.use { connection ->
                                        connection.createStatement().use { statement ->
                                            statement.executeQuery("SELECT id, owner FROM outbox ORDER BY id").use {
                                                it.next()
                                                it.getString("owner") shouldBe null
                                                it.next()
                                                it.getString("owner") shouldBe "B"
                                            }
                                        }
                                    }
                                    releaseHttp.complete(Unit)
                                    val first = a.await()
                                    first.first shouldBe 1
                                    (first.second == b.second) shouldBe false
                                } finally {
                                    releaseHttp.complete(Unit)
                                }
                            }
                        }
                        requests shouldContainExactlyInAnyOrder listOf("1", "2")
                    }
                    source.connection.use { connection ->
                        connection.createStatement().use { statement ->
                            statement.executeQuery("SELECT id, owner FROM outbox ORDER BY id").use {
                                it.next()
                                it.getInt("id") shouldBe 1
                                it.getString("owner") shouldBe "A"
                                it.next()
                                it.getInt("id") shouldBe 2
                                it.getString("owner") shouldBe "B"
                            }
                        }
                    }
                    withContext(dispatcher) {
                        shouldThrow<TransactionUnavailableException> { Transactions.currentTransaction() }
                        transactions.transaction {
                            val handle = Transactions.currentTransaction()
                            handle.createQuery("SELECT current_setting('test.worker', true)").mapTo(String::class.java).findOne().orElse("") shouldBe ""
                            handle.createQuery("SELECT 42").mapTo(Int::class.java).one()
                        } shouldBe 42
                    }
                    source.hikariPoolMXBean.activeConnections shouldBe 0
                }
            }
        }

        test("rollback kan gjøres flere ganger og bevarer typet resultat etter nestet markering") {
            postgresMarkerDataSource().use { source ->
                val transactions = JdbiTransactions(source)
                transactions.transaction {
                    val handle = Transactions.currentTransaction()
                    handle.execute("INSERT INTO marker VALUES (1)")
                    transactions.transaction {
                        Transactions.currentTransaction() shouldBeSameInstanceAs handle
                        Transactions.setRollbackOnly()
                        Transactions.setRollbackOnly()
                        handle.execute("INSERT INTO marker VALUES (2)")
                    }
                    handle.execute("INSERT INTO marker VALUES (3)")
                    handle.createQuery("SELECT COUNT(*) FROM marker").mapTo(Int::class.java).one() shouldBe 3
                    listOf("én", "to")
                } shouldBe listOf("én", "to")
                markerCount(source) shouldBe 0
                source.hikariPoolMXBean.activeConnections shouldBe 0
                transactions.transaction { Transactions.currentTransaction().execute("INSERT INTO marker VALUES (4)") }
                markerCount(source) shouldBe 1
                source.hikariPoolMXBean.activeConnections shouldBe 0
            }
        }

        test("kansellering av korutine ruller tilbake og frigjør forbindelsen til neste transaksjon") {
            postgresMarkerDataSource().use { source ->
                val transactions = JdbiTransactions(source)
                val entered = CompletableDeferred<Unit>()
                withTimeout(15_000) {
                    coroutineScope {
                        val worker =
                            launch {
                                transactions.transaction {
                                    Transactions.currentTransaction().execute("INSERT INTO marker VALUES (1)")
                                    entered.complete(Unit)
                                    awaitCancellation()
                                }
                            }
                        try {
                            entered.await()
                            source.hikariPoolMXBean.activeConnections shouldBe 1
                        } finally {
                            worker.cancelAndJoin()
                        }
                        worker.isCancelled shouldBe true
                    }
                }
                markerCount(source) shouldBe 0
                source.hikariPoolMXBean.activeConnections shouldBe 0
                transactions.transaction {
                    Transactions.currentTransaction().execute("INSERT INTO marker VALUES (2)")
                    42
                } shouldBe 42
                markerCount(source) shouldBe 1
                source.hikariPoolMXBean.activeConnections shouldBe 0
            }
        }

        test("HTTP feil etter skriving gir én kjøring og rollback uten forsøk på nytt") {
            postgresMarkerDataSource().use { source ->
                val transactions = JdbiTransactions(source)
                val calls = AtomicInteger()
                val executions = AtomicInteger()
                val enteredHttp = CompletableDeferred<Unit>()
                val releaseHttp = CompletableDeferred<Unit>()
                testApplication {
                    application {
                        routing {
                            get("/fail") {
                                calls.incrementAndGet()
                                enteredHttp.complete(Unit)
                                releaseHttp.await()
                                call.respondText("feil", status = HttpStatusCode.InternalServerError)
                            }
                        }
                    }
                    val http = createClient { expectSuccess = true }
                    withTimeout(15_000) {
                        coroutineScope {
                            val worker =
                                async {
                                    shouldThrow<ServerResponseException> {
                                        transactions.transaction {
                                            executions.incrementAndGet()
                                            Transactions.currentTransaction().execute("INSERT INTO marker VALUES (1)")
                                            http.get("/fail")
                                        }
                                    }
                                }
                            try {
                                enteredHttp.await()
                                source.hikariPoolMXBean.activeConnections shouldBe 1
                            } finally {
                                releaseHttp.complete(Unit)
                            }
                            worker.await().response.status shouldBe HttpStatusCode.InternalServerError
                        }
                    }
                }
                calls.get() shouldBe 1
                executions.get() shouldBe 1
                markerCount(source) shouldBe 0
                source.hikariPoolMXBean.activeConnections shouldBe 0
                transactions.transaction { Transactions.currentTransaction().execute("INSERT INTO marker VALUES (2)") }
                markerCount(source) shouldBe 1
                source.hikariPoolMXBean.activeConnections shouldBe 0
            }
        }
    })
