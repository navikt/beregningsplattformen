package no.nav.utbetaling.beregning.trekk

import java.sql.SQLException
import javax.sql.DataSource

import org.jdbi.v3.core.Handle
import org.jdbi.v3.core.Jdbi
import org.jdbi.v3.core.JdbiException
import org.jdbi.v3.core.kotlin.KotlinPlugin

internal class TransactionProvider(
    dataSource: DataSource,
) {
    private val jdbi = Jdbi.create(dataSource).installPlugin(KotlinPlugin())

    fun <T> transaction(
        readOnly: Boolean,
        operation: (Handle) -> T,
    ): T =
        try {
            jdbi.withHandle<T, Exception> { handle ->
                handle.setReadOnly(readOnly)
                handle.inTransaction<T, Exception> { tx -> operation(tx) }
            }
        } catch (exception: JdbiException) {
            throw exception.findSqlException() ?: exception
        }

    private fun JdbiException.findSqlException(): SQLException? = generateSequence(this as Throwable?) { it.cause }.filterIsInstance<SQLException>().firstOrNull()
}
