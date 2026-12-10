package libs.jdbc

import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

import kotlin.coroutines.CoroutineContext

import com.zaxxer.hikari.HikariDataSource
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.kotest.matchers.types.shouldBeSameInstanceAs
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield

class JdbiTransactionsTest :
    FunSpec({
        lateinit var dataSource: HikariDataSource
        lateinit var transactions: JdbiTransactions

        beforeEach {
            dataSource = transactionDataSource()
            transactions = JdbiTransactions(dataSource)
        }
        afterEach {
            dataSource.close()
        }

        test("typet resultat returneres først når endringene er committet") {
            val result =
                transactions.transaction {
                    Transactions.currentTransaction().execute("INSERT INTO marker VALUES (1)")
                    markerCount(dataSource) shouldBe 0
                    listOf("én", "to")
                }
            result shouldBe listOf("én", "to")
            markerCount(dataSource) shouldBe 1
            dataSource.hikariPoolMXBean.activeConnections shouldBe 0
        }

        test("nesting deler handle også etter suspensjon og faktisk trådbytte") {
            Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { other ->
                transactions.transaction {
                    val handle = Transactions.currentTransaction()
                    val thread = Thread.currentThread()
                    withContext(other) {
                        (Thread.currentThread() === thread) shouldBe false
                        yield()
                        transactions.transaction {
                            Transactions.currentTransaction() shouldBeSameInstanceAs handle
                            handle.execute("INSERT INTO marker VALUES (1)")
                        }
                    }
                    markerCount(dataSource) shouldBe 0
                }
            }
            markerCount(dataSource) shouldBe 1
        }

        test("feil etter suspensjon ruller tilbake og bevarer årsaken") {
            val cause = IllegalArgumentException("årsak")
            val failure = IllegalStateException("feil", cause)
            val thrown =
                shouldThrow<IllegalStateException> {
                    transactions.transaction {
                        Transactions.currentTransaction().execute("INSERT INTO marker VALUES (1)")
                        yield()
                        throw failure
                    }
                }
            generateSequence<Throwable>(thrown) { it.cause }.last() shouldBeSameInstanceAs cause
            markerCount(dataSource) shouldBe 0
            transactions.transaction { Transactions.currentTransaction().execute("INSERT INTO marker VALUES (2)") }
            markerCount(dataSource) shouldBe 1
        }

        test("rollback only er monoton og returnerer opprinnelig forretningsresultat") {
            transactions.transaction {
                Transactions.currentTransaction().execute("INSERT INTO marker VALUES (1)")
                transactions.transaction { Transactions.setRollbackOnly() }
                Transactions.setRollbackOnly()
                Transactions.currentTransaction().execute("INSERT INTO marker VALUES (2)")
                42
            } shouldBe 42
            markerCount(dataSource) shouldBe 0
            transactions.transaction { 7 } shouldBe 7
        }

        test("fanget indre feil markerer ikke automatisk rollback") {
            transactions.transaction {
                shouldThrow<IllegalArgumentException> {
                    transactions.transaction { throw IllegalArgumentException("fanget") }
                }
                Transactions.currentTransaction().execute("INSERT INTO marker VALUES (1)")
            }
            markerCount(dataSource) shouldBe 1
        }

        test("statisk oppslag uten kontekst låner ingen forbindelse") {
            shouldThrow<TransactionUnavailableException> { Transactions.currentTransaction() }
            shouldThrow<TransactionUnavailableException> { Transactions.setRollbackOnly() }
            dataSource.hikariPoolMXBean.activeConnections shouldBe 0
        }

        test("fremmed eier avvises mens statisk oppslag støtter begge røtter") {
            val other = JdbiTransactions(dataSource)
            transactions.transaction {
                val handle = Transactions.currentTransaction()
                shouldThrow<IllegalStateException> { other.transaction { error("skal ikke kjøres") } }
                handle.execute("INSERT INTO marker VALUES (1)")
                Transactions.setRollbackOnly()
                Transactions.currentTransaction() shouldBeSameInstanceAs handle
                dataSource.hikariPoolMXBean.activeConnections shouldBe 1
            }
            markerCount(dataSource) shouldBe 0
            other.transaction {
                Transactions.currentTransaction().isInTransaction shouldBe true
                Transactions.currentTransaction().execute("INSERT INTO marker VALUES (2)")
                Transactions.setRollbackOnly()
            }
            markerCount(dataSource) shouldBe 0
        }

        test("utgått kontekst og lukket handle avvises uten ny forbindelse") {
            lateinit var stale: CoroutineContext
            transactions.transaction { stale = currentCoroutineContext() }
            withContext(stale.minusKey(Job)) {
                shouldThrow<TransactionUnavailableException> { Transactions.currentTransaction() }
                shouldThrow<TransactionUnavailableException> { Transactions.setRollbackOnly() }
            }

            shouldThrow<IllegalStateException> {
                transactions.transaction {
                    shouldThrow<org.jdbi.v3.core.transaction.TransactionException> {
                        Transactions.currentTransaction().close()
                    }
                    shouldThrow<TransactionUnavailableException> { Transactions.currentTransaction() }
                    Transactions.setRollbackOnly()
                }
            }
            dataSource.hikariPoolMXBean.activeConnections shouldBe 0
        }

        test("kansellering under suspensjon frigjør forbindelsen og ruller tilbake") {
            val entered = CompletableDeferred<Unit>()
            val worker =
                CoroutineScope(currentCoroutineContext()).launch {
                    transactions.transaction {
                        Transactions.currentTransaction().execute("INSERT INTO marker VALUES (1)")
                        entered.complete(Unit)
                        awaitCancellation()
                    }
                }
            withTimeout(10_000) { entered.await() }
            worker.cancelAndJoin()
            markerCount(dataSource) shouldBe 0
            dataSource.hikariPoolMXBean.activeConnections shouldBe 0
            transactions.transaction { 42 } shouldBe 42
        }

        test("statisk oppslag avviser avsluttet databaseøkt og kansellert jobb") {
            shouldThrow<IllegalStateException> {
                transactions.transaction {
                    Transactions.currentTransaction().rollback()
                    shouldThrow<TransactionUnavailableException> { Transactions.currentTransaction() }
                    shouldThrow<TransactionUnavailableException> { Transactions.setRollbackOnly() }
                    throw IllegalStateException("allerede avsluttet")
                }
            }
            transactions.transaction {
                supervisorScope {
                    val accessorFailure = CompletableDeferred<Throwable?>()
                    val rollbackFailure = CompletableDeferred<Throwable?>()
                    val cancelled =
                        async(start = CoroutineStart.UNDISPATCHED) {
                            currentCoroutineContext()[Job]!!.cancel()
                            accessorFailure.complete(runCatching { Transactions.currentTransaction() }.exceptionOrNull())
                            rollbackFailure.complete(runCatching { Transactions.setRollbackOnly() }.exceptionOrNull())
                        }
                    accessorFailure.await().shouldBeInstanceOf<kotlinx.coroutines.CancellationException>()
                    rollbackFailure.await().shouldBeInstanceOf<kotlinx.coroutines.CancellationException>()
                    shouldThrow<kotlinx.coroutines.CancellationException> { cancelled.await() }
                }
            }
            dataSource.hikariPoolMXBean.activeConnections shouldBe 0
        }

        test("kansellering før oppstart åpner ingen forbindelse") {
            val job = Job().apply { cancel() }
            val worker = CoroutineScope(currentCoroutineContext() + job).async { transactions.transaction { error("ikke kjør") } }
            shouldThrow<kotlinx.coroutines.CancellationException> { worker.await() }
            dataSource.hikariPoolMXBean.activeConnections shouldBe 0
        }

        test("kansellering rett før commit ruller tilbake") {
            val worker =
                CoroutineScope(currentCoroutineContext()).launch {
                    transactions.transaction {
                        Transactions.currentTransaction().execute("INSERT INTO marker VALUES (1)")
                        currentCoroutineContext()[Job]!!.cancel()
                    }
                }
            worker.join()
            markerCount(dataSource) shouldBe 0
            dataSource.hikariPoolMXBean.activeConnections shouldBe 0
        }

        test("synkrone innganger fullfører uten å bruke inngangstrådene til JDBC") {
            val executor =
                Executors.newFixedThreadPool(2) { task ->
                    Thread(task, "synkron-inngang").apply { isDaemon = true }
                }
            val workers =
                (1..2).map { id ->
                    executor.submit<Int> {
                        runBlocking {
                            transactions.transaction {
                                Transactions.currentTransaction().execute("INSERT INTO marker VALUES (?)", id)
                                yield()
                                id
                            }
                        }
                    }
                }
            try {
                workers.map { it.get(5, TimeUnit.SECONDS) } shouldBe listOf(1, 2)
                markerCount(dataSource) shouldBe 2
                dataSource.hikariPoolMXBean.activeConnections shouldBe 0
            } finally {
                workers.forEach { it.cancel(true) }
                executor.shutdownNow()
                executor.awaitTermination(5, TimeUnit.SECONDS) shouldBe true
            }
        }

        test("to røtter kan suspendere og nestes på samme enkle forretningsdispatcher") {
            Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { dispatcher ->
                JdbiTransactions(dataSource, dispatcher).let { singleThreadTransactions ->
                    val entered = CompletableDeferred<Unit>()
                    val release = CompletableDeferred<Unit>()
                    withTimeout(10_000) {
                        kotlinx.coroutines.coroutineScope {
                            val first =
                                async(dispatcher) {
                                    singleThreadTransactions.transaction {
                                        val handle = Transactions.currentTransaction()
                                        handle.execute("INSERT INTO marker VALUES (1)")
                                        entered.complete(Unit)
                                        release.await()
                                        singleThreadTransactions.transaction {
                                            Transactions.currentTransaction() shouldBeSameInstanceAs handle
                                        }
                                        1
                                    }
                                }
                            entered.await()
                            try {
                                async(dispatcher) {
                                    singleThreadTransactions.transaction {
                                        Transactions.currentTransaction().execute("INSERT INTO marker VALUES (2)")
                                        yield()
                                        2
                                    }
                                }.await() shouldBe 2
                            } finally {
                                release.complete(Unit)
                            }
                            first.await() shouldBe 1
                        }
                    }
                    markerCount(dataSource) shouldBe 2
                }
            }
        }

        test("ekstern kansellering av synkron inngang ruller tilbake og frigjør konteksten") {
            val executor = Executors.newSingleThreadExecutor()
            val entered = CompletableDeferred<Job>()
            val worker =
                executor.submit<Int> {
                    runBlocking {
                        transactions.transaction {
                            Transactions.currentTransaction().execute("INSERT INTO marker VALUES (1)")
                            entered.complete(currentCoroutineContext()[Job]!!)
                            awaitCancellation()
                        }
                    }
                }
            try {
                val job = withTimeout(5_000) { entered.await() }
                val cancellation = kotlinx.coroutines.CancellationException("avbrutt utenfra")
                job.cancel(cancellation)
                shouldThrow<java.util.concurrent.ExecutionException> { worker.get(5, TimeUnit.SECONDS) }
                    .cause.shouldBeInstanceOf<kotlinx.coroutines.CancellationException>()
                markerCount(dataSource) shouldBe 0
                dataSource.hikariPoolMXBean.activeConnections shouldBe 0
                transactions.transaction { 42 } shouldBe 42
            } finally {
                worker.cancel(true)
                executor.shutdownNow()
                executor.awaitTermination(5, TimeUnit.SECONDS) shouldBe true
            }
        }
    })

internal fun transactionDataSource(): HikariDataSource =
    Jdbc
        .initialize(JdbcConfig("jdbc:h2:mem:${UUID.randomUUID()};DB_CLOSE_DELAY=-1", "sa", "")) {
            maximumPoolSize = 4
            minimumIdle = 0
        }.also { source ->
            source.connection.use { connection ->
                connection.createStatement().use { it.execute("CREATE TABLE marker (id INT PRIMARY KEY)") }
            }
        }

internal fun markerCount(dataSource: HikariDataSource): Int =
    dataSource.connection.use { connection ->
        connection.createStatement().use { statement ->
            statement.executeQuery("SELECT COUNT(*) FROM marker").use {
                it.next()
                it.getInt(1)
            }
        }
    }
