package no.nav.utbetaling.beregning.beregningsmottak.intern

import javax.sql.DataSource

import org.jdbi.v3.core.Handle
import org.jdbi.v3.core.HandleScope
import org.jdbi.v3.core.Jdbi
import org.jdbi.v3.core.kotlin.KotlinPlugin

// TODO: Noe slikt burde nok bo i beregningsplattform om vi skal bruke jdbi
internal class TransactionProvider(
    dataSource: DataSource,
) {
    private val jdbi =
        Jdbi
            .create(dataSource)
            .installPlugin(KotlinPlugin())
            // Denne er defualt, men eksplisitt satt for å være tydlig
            .apply { handleScope = HandleScope.threadLocal() }

    // Jdbi gjenbruker handle og transaksjon som     private val transactionProvider = TransactionProvider(dataSource)allerede er åpne på samme tråd.
    // Bare det ytterste kallet committer/ruller tilbake.
    // Må ikke brukes på tvers av tråder (launch, async, withContext).
    fun <T> transaction(block: Handle.() -> T): T = jdbi.inTransaction<T, Exception> { it.block() }
}
