package libs.jdbc

import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Proxy
import java.sql.Connection
import java.sql.SQLException
import java.util.concurrent.Executors
import javax.sql.DataSource

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield

class JdbiTransactionsCleanupTest :
    FunSpec({
        test("ytterste transaksjon åpner og fullfører bare én gang på IO-dispatcheren") {
            transactionDataSource().use { source ->
                val fault = FaultyDataSource(source)
                val transactions = JdbiTransactions(fault)
                transactions.transaction {
                    val handle = Transactions.currentTransaction()
                    transactions.transaction { Transactions.currentTransaction() shouldBe handle }
                    42
                } shouldBe 42
                fault.opens shouldBe 1
                fault.begins shouldBe 1
                fault.commits shouldBe 1
                fault.rollbacks shouldBe 0
                fault.closes shouldBe 1
                fault.threads.all { !it.isVirtual && it.name.startsWith("DefaultDispatcher-worker-") } shouldBe true
                source.isClosed shouldBe false
            }
        }

        test("transaksjoner lukker ikke datakilden eller lånt dispatcher") {
            transactionDataSource().use { source ->
                Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { dispatcher ->
                    val transactions = JdbiTransactions(source, dispatcher)
                    transactions.transaction { 42 } shouldBe 42
                    transactions.transaction { 43 } shouldBe 43
                    source.isClosed shouldBe false
                    withContext(dispatcher) { 7 } shouldBe 7
                    markerCount(source) shouldBe 0
                }
            }
        }

        test("opprinnelig feil og årsak bevares når både rollback og lukking feiler") {
            transactionDataSource().use { source ->
                val rollback = SQLException("rollback")
                val close = SQLException("close")
                val fault = FaultyDataSource(source, rollback, close)
                val transactions = JdbiTransactions(fault)
                val cause = IllegalArgumentException("opprinnelig årsak")
                val original = IllegalStateException("opprinnelig feil", cause)

                val thrown =
                    shouldThrow<IllegalStateException> {
                        transactions.transaction {
                            Transactions.currentTransaction().execute("INSERT INTO marker VALUES (1)")
                            yield()
                            throw original
                        }
                    }

                val failures = allFailures(thrown)
                failures shouldContain original
                failures shouldContain cause
                failures shouldContain rollback
                failures shouldContain close
                fault.commits shouldBe 0
                fault.rollbacks shouldBe 1
                fault.closes shouldBe 1
                source.hikariPoolMXBean.activeConnections shouldBe 0
                markerCount(source) shouldBe 0
            }
        }

        test("feilet normal rollback må ikke returnere forretningsresultatet") {
            transactionDataSource().use { source ->
                val rollback = SQLException("rollback")
                val fault = FaultyDataSource(source, rollbackFailure = rollback)
                val transactions = JdbiTransactions(fault)
                val thrown =
                    shouldThrow<org.jdbi.v3.core.transaction.TransactionException> {
                        transactions.transaction {
                            Transactions.setRollbackOnly()
                            "forretningsresultat"
                        }
                    }
                allFailures(thrown) shouldContain rollback
                fault.commits shouldBe 0
                fault.rollbacks shouldBe 1
                fault.closes shouldBe 1
                source.hikariPoolMXBean.activeConnections shouldBe 0
            }
        }

        test("feilet lukking etter commit må ikke returnere forretningsresultatet") {
            transactionDataSource().use { source ->
                val close = SQLException("close")
                val fault = FaultyDataSource(source, closeFailure = close)
                val thrown =
                    shouldThrow<org.jdbi.v3.core.CloseException> {
                        JdbiTransactions(fault).transaction {
                            Transactions.currentTransaction().execute("INSERT INTO marker VALUES (1)")
                            42
                        }
                    }
                allFailures(thrown) shouldContain close
                fault.commits shouldBe 1
                fault.rollbacks shouldBe 0
                fault.closes shouldBe 1
                markerCount(source) shouldBe 1
                source.hikariPoolMXBean.activeConnections shouldBe 0
            }
        }

        test("kansellering bevarer årsak og begge oppryddingsfeil") {
            transactionDataSource().use { source ->
                val rollback = SQLException("rollback")
                val close = SQLException("close")
                val fault = FaultyDataSource(source, rollback, close)
                val transactions = JdbiTransactions(fault)
                val cause = IllegalStateException("årsak")
                val cancellation = CancellationException("kansellert", cause)
                supervisorScope {
                    val entered = CompletableDeferred<Unit>()
                    val worker =
                        async {
                            transactions.transaction {
                                Transactions.currentTransaction().execute("INSERT INTO marker VALUES (1)")
                                entered.complete(Unit)
                                kotlinx.coroutines.awaitCancellation()
                            }
                        }
                    withTimeout(10_000) { entered.await() }
                    worker.cancel(cancellation)
                    val thrown = shouldThrow<CancellationException> { worker.await() }
                    allFailures(thrown) shouldContain cause
                    allFailures(thrown) shouldContain rollback
                    allFailures(thrown) shouldContain close
                }
                fault.rollbacks shouldBe 1
                fault.closes shouldBe 1
                source.hikariPoolMXBean.activeConnections shouldBe 0
                markerCount(source) shouldBe 0
            }
        }

        test("allerede kansellert coroutine når aldri åpning av forbindelse") {
            transactionDataSource().use { source ->
                val fault = FaultyDataSource(source)
                val transactions = JdbiTransactions(fault)
                supervisorScope {
                    val worker =
                        async(start = CoroutineStart.UNDISPATCHED) {
                            currentCoroutineContext()[Job]!!.cancel()
                            transactions.transaction { error("skal ikke kjøre") }
                        }
                    shouldThrow<CancellationException> { worker.await() }
                }
                fault.opens shouldBe 0
            }
        }
    })

private class FaultyDataSource(
    private val source: DataSource,
    private val rollbackFailure: SQLException? = null,
    private val closeFailure: SQLException? = null,
) : DataSource by source {
    var opens = 0
    var begins = 0
    var commits = 0
    var rollbacks = 0
    var closes = 0
    val threads = mutableListOf<Thread>()

    override fun getConnection(): Connection {
        opens++
        threads.add(Thread.currentThread())
        val connection = source.connection
        return Proxy.newProxyInstance(
            Connection::class.java.classLoader,
            arrayOf(Connection::class.java),
        ) { _, method, arguments ->
            try {
                val result = method.invoke(connection, *(arguments ?: emptyArray()))
                when (method.name) {
                    "setAutoCommit" -> {
                        if (arguments?.firstOrNull() == false) begins++
                        threads.add(Thread.currentThread())
                    }
                    "commit" -> {
                        commits++
                        threads.add(Thread.currentThread())
                    }
                    "rollback" -> {
                        rollbacks++
                        threads.add(Thread.currentThread())
                        rollbackFailure?.let { throw it }
                    }
                    "close" -> {
                        closes++
                        threads.add(Thread.currentThread())
                        closeFailure?.let { throw it }
                    }
                }
                result
            } catch (failure: InvocationTargetException) {
                throw failure.targetException
            }
        } as Connection
    }
}

private fun allFailures(failure: Throwable): Set<Throwable> {
    val seen = mutableSetOf<Throwable>()
    fun collect(current: Throwable) {
        if (!seen.add(current)) return
        current.cause?.let(::collect)
        current.suppressed.forEach(::collect)
    }
    collect(failure)
    return seen
}
