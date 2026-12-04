package no.nav.utbetaling.beregning.skattekort.intern

import javax.sql.DataSource

import org.jdbi.v3.core.Handle
import org.jdbi.v3.core.HandleScope
import org.jdbi.v3.core.Jdbi

internal class TransactionProvider(
    dataSource: DataSource,
) {
    private val jdbi =
        Jdbi.create(dataSource).apply {
            handleScope = HandleScope.threadLocal()
        }

    // Nestede kall på samme tråd deler transaksjon. Bare ytterste kall committer.
    // Ikke bytt tråd med launch, async eller withContext inne i blokken.
    fun <T> transaction(block: Handle.() -> T): T = jdbi.inTransaction<T, Exception> { it.block() }
}
