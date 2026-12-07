package no.nav.utbetaling.beregning.beregningsplattform

import javax.sql.DataSource

import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

import org.jdbi.v3.core.Handle
import org.jdbi.v3.core.Jdbi
import org.jdbi.v3.core.kotlin.KotlinPlugin
import org.jdbi.v3.core.kotlin.inCoroutineContext

internal class TransactionProvider(
    dataSource: DataSource,
) {
    private val coroutineContextLock = Any()

    private val jdbi =
        Jdbi
            .create(dataSource)
            .installPlugin(KotlinPlugin(enableCoroutineSupport = true))
            //.installPlugin(KotlinPlugin())
            // .apply { handleScope = HandleScope.threadLocal() }

    // Nestede kall deler transaksjon på samme tråd. Blokken må ikke suspendere eller bytte tråd.
    fun <T> transaction(block: Handle.() -> T): T = jdbi.inTransaction<T, Exception> { it.block() }

    /**
     * Nestede kall deler transaksjonen, også etter suspensjon eller trådbytte.
     * JDBC er fortsatt blokkerende. Bruk en egnet dispatcher og ikke del handle mellom parallelle arbeidere.
     * Blokken må ikke selv committe, rulle tilbake, lukke eller returnere handle.
     */
    suspend fun <T> suspendTransaction(block: suspend Handle.() -> T): T {
        currentCoroutineContext().ensureActive()
        val existing = currentCoroutineContext()[ActiveTransaction]
        if (existing?.provider === this) {
            return block(existing.handle)
        }
        check(jdbi.handleScope.get() == null) {
            "En suspenderende transaksjon kan ikke starte inne i en synkron transaksjon"
        }

        return withHandleContext(null) {
            jdbi.open().use { handle ->
                try {
                    handle.begin()
                    val result =
                        withHandleContext(handle, ActiveTransaction(this, handle)) {
                            block(handle)
                        }
                    currentCoroutineContext().ensureActive()
                    handle.commit()
                    result
                } catch (failure: Throwable) {
                    try {
                        if (handle.isInTransaction) {
                            handle.rollback()
                        }
                    } catch (rollbackFailure: Throwable) {
                        failure.addSuppressed(rollbackFailure)
                    }
                    throw failure
                }
            }
        }
    }

    private suspend fun <T> withHandleContext(
        handle: Handle?,
        activeTransaction: CoroutineContext = EmptyCoroutineContext,
        block: suspend () -> T,
    ): T =
        coroutineScope {
            // Jdbi endrer en delt kontekstmal. Kopier den til en coroutine med utsatt oppstart under samme lås.
            // Bare opprettelsen av konteksten låses; databasearbeid og suspensjon skjer utenfor låsen.
            val work =
                synchronized(coroutineContextLock) {
                    async(jdbi.inCoroutineContext(handle) + activeTransaction, start = CoroutineStart.LAZY) {
                        block()
                    }
                }
            work.await()
        }

    private class ActiveTransaction(
        val provider: TransactionProvider,
        val handle: Handle,
    ) : AbstractCoroutineContextElement(Key) {
        companion object Key : CoroutineContext.Key<ActiveTransaction>
    }
}
