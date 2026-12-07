package no.nav.utbetaling.beregning.beregningsplattform

import javax.sql.DataSource

import org.jdbi.v3.core.Handle
import org.jdbi.v3.core.HandleScope
import org.jdbi.v3.core.Jdbi
import org.jdbi.v3.core.kotlin.KotlinPlugin

internal class TransactionProvider(
    dataSource: DataSource,
) {
    private val jdbi =
        Jdbi
            .create(dataSource)
            .installPlugin(KotlinPlugin())
            .apply { handleScope = HandleScope.threadLocal() }

    // Nestede kall deler transaksjon på samme tråd. Blokken må ikke suspendere eller bytte tråd.
    fun <T> transaction(block: Handle.() -> T): T = jdbi.inTransaction<T, Exception> { it.block() }
}
