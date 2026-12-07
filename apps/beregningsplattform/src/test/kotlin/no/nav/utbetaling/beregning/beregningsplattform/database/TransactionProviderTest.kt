package no.nav.utbetaling.beregning.beregningsplattform.database

import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import javax.sql.DataSource

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield

import com.zaxxer.hikari.HikariDataSource
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.types.shouldBeSameInstanceAs
import libs.jdbc.Jdbc
import libs.jdbc.JdbcConfig
import org.jdbi.v3.core.Handle
import org.testcontainers.containers.PostgreSQLContainer

import no.nav.utbetaling.beregning.beregningsplattform.TransactionProvider

class TransactionProviderTest :
    FunSpec({
        val postgres = PostgreSQLContainer<Nothing>("postgres:18-alpine")
        lateinit var dataSource: HikariDataSource
        lateinit var moduleTransaction: (Handle.() -> Unit) -> Unit
        lateinit var provider: TransactionProvider

        beforeSpec {
            postgres.start()
            dataSource =
                Jdbc.initialize(JdbcConfig(postgres.jdbcUrl, postgres.username, postgres.password)) {
                    maximumPoolSize = 12
                }
            provider = TransactionProvider(dataSource)
            moduleTransaction = provider::transaction
            dataSource.connection.use { connection ->
                connection.createStatement().use { statement ->
                    statement.execute("CREATE TABLE transaction_provider_test (id INTEGER PRIMARY KEY)")
                }
            }
        }

        afterEach {
            dataSource.connection.use { connection ->
                connection.createStatement().use { statement ->
                    statement.execute("TRUNCATE TABLE transaction_provider_test")
                }
            }
        }

        afterSpec {
            dataSource.close()
            postgres.stop()
        }

        test("nestede modulkall deler handle og commit skjer etter ytre kall") {
            var ytreHandle: Handle? = null
            moduleTransaction {
                ytreHandle = this
                execute("INSERT INTO transaction_provider_test (id) VALUES (1)")

                moduleTransaction {
                    this shouldBe ytreHandle
                    execute("INSERT INTO transaction_provider_test (id) VALUES (2)")
                }

                dataSource.connection.use { connection ->
                    connection.createStatement().use { statement ->
                        statement.executeQuery("SELECT COUNT(*) FROM transaction_provider_test").use { result ->
                            result.next()
                            result.getInt(1) shouldBe 0
                        }
                    }
                }
            }

            rowCount(dataSource) shouldBe 2
        }

        test("feil ruller tilbake begge modulkall og neste transaksjon kan fullføres") {
            val feil = IllegalStateException("testfeil")

            shouldThrow<IllegalStateException> {
                moduleTransaction {
                    execute("INSERT INTO transaction_provider_test (id) VALUES (1)")
                    moduleTransaction {
                        execute("INSERT INTO transaction_provider_test (id) VALUES (2)")
                    }
                    throw feil
                }
            } shouldBe feil

            rowCount(dataSource) shouldBe 0
            moduleTransaction {
                execute("INSERT INTO transaction_provider_test (id) VALUES (3)")
            }
            rowCount(dataSource) shouldBe 1
        }

        test("transaksjonscallback kan returnere en typet verdi") {
            val typedTransaction: (Handle.() -> Int) -> Int = provider::transaction

            val result =
                typedTransaction {
                    execute("INSERT INTO transaction_provider_test (id) VALUES (1)")
                    createQuery("SELECT COUNT(*) FROM transaction_provider_test")
                        .mapTo(Int::class.java)
                        .one()
                }

            result shouldBe 1
            rowCount(dataSource) shouldBe 1
        }

        test("suspenderende transaksjoner bevarer handle ved trådbytte og nestede modulkall") {
            Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { dispatcher ->
                val result =
                    provider.suspendTransaction {
                        val outerHandle = this
                        val outerThread = Thread.currentThread().threadId()
                        val transactionId = createQuery("SELECT txid_current()").mapTo(Long::class.java).one()
                        execute("INSERT INTO transaction_provider_test (id) VALUES (1)")

                        withContext(dispatcher) {
                            Thread.currentThread().threadId() shouldNotBe outerThread
                            yield()
                            moduleTransaction {
                                this shouldBeSameInstanceAs outerHandle
                                createQuery("SELECT txid_current()").mapTo(Long::class.java).one() shouldBe transactionId
                            }
                            provider.suspendTransaction {
                                this shouldBeSameInstanceAs outerHandle
                                execute("INSERT INTO transaction_provider_test (id) VALUES (2)")
                            }
                        }

                        moduleTransaction {
                            this shouldBeSameInstanceAs outerHandle
                            createQuery("SELECT txid_current()").mapTo(Long::class.java).one() shouldBe transactionId
                        }
                        rowCount(dataSource) shouldBe 0
                        createQuery("SELECT COUNT(*) FROM transaction_provider_test").mapTo(Int::class.java).one()
                    }

                result shouldBe 2
                rowCount(dataSource) shouldBe 2
                dataSource.hikariPoolMXBean.activeConnections shouldBe 0
            }
        }

        test("feil etter suspensjon ruller tilbake nestede endringer og bevarer unntaket") {
            val failure = IllegalStateException("Feil etter suspensjon")

            val reportedFailure =
                shouldThrow<IllegalStateException> {
                    provider.suspendTransaction {
                        execute("INSERT INTO transaction_provider_test (id) VALUES (1)")
                        provider.suspendTransaction {
                            yield()
                            execute("INSERT INTO transaction_provider_test (id) VALUES (2)")
                        }
                        throw failure
                    }
                }
            reportedFailure.message shouldBe failure.message
            generateSequence<Throwable>(reportedFailure) { it.cause }.last() shouldBeSameInstanceAs failure

            rowCount(dataSource) shouldBe 0
            dataSource.hikariPoolMXBean.activeConnections shouldBe 0
            provider.suspendTransaction {
                execute("INSERT INTO transaction_provider_test (id) VALUES (3)")
            }
            rowCount(dataSource) shouldBe 1
        }

        test("kansellering ruller tilbake transaksjonen og frigjør forbindelsen") {
            withTimeout(10_000) {
                coroutineScope {
                    val started = CompletableDeferred<Unit>()
                    val worker =
                        launch {
                            provider.suspendTransaction {
                                execute("INSERT INTO transaction_provider_test (id) VALUES (1)")
                                started.complete(Unit)
                                awaitCancellation()
                            }
                        }

                    started.await()
                    worker.cancelAndJoin()
                    worker.isCancelled shouldBe true
                }
            }

            rowCount(dataSource) shouldBe 0
            dataSource.hikariPoolMXBean.activeConnections shouldBe 0
            moduleTransaction {
                execute("INSERT INTO transaction_provider_test (id) VALUES (2)")
            }
            rowCount(dataSource) shouldBe 1
        }

        test("parallelle coroutine-arbeidere på ulike tråder har egne transaksjoner og arbeidsenheter") {
            val workers = 8
            val started = AtomicInteger()
            val allStarted = CompletableDeferred<Unit>()
            val read = AtomicInteger()
            val allRead = CompletableDeferred<Unit>()

            val transactionIds =
                Executors.newFixedThreadPool(4).asCoroutineDispatcher().use { dispatcher ->
                    withContext(dispatcher) {
                        withTimeout(15_000) {
                            coroutineScope {
                                (1..workers).map { id ->
                                    async {
                                        provider.suspendTransaction {
                                            execute("INSERT INTO transaction_provider_test (id) VALUES (?)", id)
                                            createQuery("SELECT set_config('test.transaction_work_id', :id, true)")
                                                .bind("id", id.toString())
                                                .mapTo(String::class.java)
                                                .one()
                                            val transactionId = createQuery("SELECT txid_current()").mapTo(Long::class.java).one()
                                            if (started.incrementAndGet() == workers) {
                                                allStarted.complete(Unit)
                                            }
                                            allStarted.await()
                                            yield()
                                            moduleTransaction {
                                                createQuery("SELECT current_setting('test.transaction_work_id')")
                                                    .mapTo(String::class.java).one() shouldBe id.toString()
                                                createQuery("SELECT txid_current()").mapTo(Long::class.java).one() shouldBe transactionId
                                                createQuery("SELECT id FROM transaction_provider_test")
                                                    .mapTo(Int::class.java).one() shouldBe id
                                            }
                                            if (read.incrementAndGet() == workers) {
                                                allRead.complete(Unit)
                                            }
                                            allRead.await()
                                            transactionId
                                        }
                                    }
                                }.awaitAll()
                            }
                        }
                    }
                }

            transactionIds.distinct().size shouldBe workers
            rowCount(dataSource) shouldBe workers
            dataSource.hikariPoolMXBean.activeConnections shouldBe 0
        }

        test("suspenderende transaksjon avvises inne i en synkron transaksjon uten coroutine-kontekst") {
            shouldThrow<IllegalStateException> {
                moduleTransaction {
                    execute("INSERT INTO transaction_provider_test (id) VALUES (1)")
                    runBlocking {
                        provider.suspendTransaction {
                            execute("INSERT INTO transaction_provider_test (id) VALUES (2)")
                        }
                    }
                }
            }.message shouldBe "En suspenderende transaksjon kan ikke starte inne i en synkron transaksjon"

            rowCount(dataSource) shouldBe 0
            dataSource.hikariPoolMXBean.activeConnections shouldBe 0
        }
    })

private fun rowCount(dataSource: DataSource): Int =
    dataSource.connection.use { connection ->
        connection.createStatement().use { statement ->
            statement.executeQuery("SELECT COUNT(*) FROM transaction_provider_test").use { result ->
                result.next()
                result.getInt(1)
            }
        }
    }
