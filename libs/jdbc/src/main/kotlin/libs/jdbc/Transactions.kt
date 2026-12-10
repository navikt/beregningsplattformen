package libs.jdbc

import javax.sql.DataSource

import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.ContinuationInterceptor
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext

import org.jdbi.v3.core.Handle
import org.jdbi.v3.core.Jdbi
import org.jdbi.v3.core.kotlin.KotlinPlugin
import org.jdbi.v3.core.kotlin.inCoroutineContext
import org.jdbi.v3.core.kotlin.inTransactionUnchecked

interface Transactions {
    suspend fun <T> transaction(block: suspend () -> T): T

    companion object {
        suspend fun currentTransaction(): Handle = activeTransaction().handle

        suspend fun setRollbackOnly() {
            activeTransaction().rollbackOnly = true
        }

        private suspend fun activeTransaction(): ActiveTransaction {
            val context = currentCoroutineContext()
            context.ensureActive()
            val active = context[ActiveTransaction]
            if (active == null || !active.isAvailable()) {
                throw TransactionUnavailableException()
            }
            return active
        }
    }
}

class TransactionUnavailableException : IllegalStateException("Ingen aktiv transaksjon funnet")

class JdbiTransactions internal constructor(
    dataSource: DataSource,
    private val blockContext: CoroutineContext,
) : Transactions {
    constructor(dataSource: DataSource) : this(dataSource, EmptyCoroutineContext)

    private val jdbi = Jdbi.create(dataSource).installPlugin(KotlinPlugin(enableCoroutineSupport = true))
    private val contextLock = Any()

    override suspend fun <T> transaction(block: suspend () -> T): T {
        currentCoroutineContext().ensureActive()
        currentCoroutineContext()[ActiveTransaction]?.let {
            checkOwner(it)
            return block()
        }
        return withContext(Dispatchers.IO) {
            withHandleContext(null) {
                val parentContext = currentCoroutineContext()
                parentContext.ensureActive()
                try {
                    jdbi.inTransactionUnchecked { handle ->
                        val active = ActiveTransaction(this@JdbiTransactions, handle)
                        try {
                            val result =
                                runBlocking(parentContext.minusKey(ContinuationInterceptor) + blockContext) {
                                    withHandleContext(handle, active) { block() }
                                }
                            parentContext.ensureActive()
                            if (active.rollbackOnly) handle.rollback()
                            result
                        } finally {
                            active.live = false
                        }
                    }
                } catch (failure: Throwable) {
                    failure.suppressed.forEach { failure.addCleanupFailure(it) }
                    throw failure
                }
            }
        }
    }

    private fun checkOwner(active: ActiveTransaction) {
        check(active.owner === this) { "A different transaction provider owns this coroutine transaction" }
        check(active.isAvailable()) { "The coroutine transaction is no longer active" }
    }

    private suspend fun <T> withHandleContext(
        handle: Handle?,
        active: CoroutineContext = EmptyCoroutineContext,
        block: suspend () -> T,
    ): T =
        coroutineScope {
            // Jdbi endrer en delt kontekstmal; bare oppretting og kopiering av konteksten må låses.
            val work =
                synchronized(contextLock) {
                    async(jdbi.inCoroutineContext(handle) + active, start = CoroutineStart.LAZY) { block() }
                }
            work.await()
        }
}

private class ActiveTransaction(
    val owner: JdbiTransactions,
    val handle: Handle,
) : AbstractCoroutineContextElement(Key) {
    @Volatile
    var live = true

    @Volatile
    var rollbackOnly = false

    fun isAvailable(): Boolean = live && !handle.isClosed && handle.isInTransaction

    companion object Key : CoroutineContext.Key<ActiveTransaction>
}

private fun Throwable.addCleanupFailure(secondary: Throwable) {
    if (secondary !== this && suppressed.none { it === secondary }) addSuppressed(secondary)
    // Korutinens feilgjenoppretting kan erstatte kopien ved neste async-grense og miste undertrykte unntak.
    recoveredCause()?.addCleanupFailure(secondary)
}

private fun Throwable.recoveredCause(): Throwable? =
    cause?.takeIf {
        it !== this && it.javaClass == javaClass && stackTrace.any { frame -> frame.className.startsWith("_COROUTINE.") }
    }
