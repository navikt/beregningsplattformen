package apps.beregningsplattform

import javax.sql.DataSource

import libs.beregningcontext.BeregningContext
import libs.beregningcontext.Outbox
import org.jdbi.v3.core.Handle
import org.jdbi.v3.core.HandleScope
import org.jdbi.v3.core.Jdbi
import org.jdbi.v3.core.kotlin.KotlinPlugin

internal class BeregningContextProvider(
    dataSource: DataSource,
) {
    private val jdbi =
        Jdbi
            .create(dataSource)
            .installPlugin(KotlinPlugin())
            // Denne er default, men eksplisitt satt for å være tydelig
            .apply { handleScope = HandleScope.threadLocal() }

    fun beregningContext(): BeregningContext = TransactionalBeregningContext(jdbi, Outbox())

    // Hver invoke åpner en transaksjon, og blokken får en context som har handle.
    // Nestede invoke på samme tråd blir med i den ytterste transaksjonen (HandleScope.threadLocal()).
    private class TransactionalBeregningContext(
        private val jdbi: Jdbi,
        override val outbox: Outbox,
        private val aktivHandle: Handle? = null,
    ) : BeregningContext {
        override val handle: Handle
            get() = checkNotNull(aktivHandle) { "handle er bare tilgjengelig inne i invoke { }" }

        override fun <R> invoke(block: BeregningContext.() -> R): R =
            jdbi.inTransaction<R, Exception> { handle ->
                TransactionalBeregningContext(jdbi, outbox, handle).block()
                // TODO: lagre ned meldinger fra outbox med samme handle her, så de blir med i transaksjonen
            }
    }
}
