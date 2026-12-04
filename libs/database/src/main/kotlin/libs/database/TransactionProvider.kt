package libs.database

import javax.sql.DataSource

import org.jdbi.v3.core.Handle
import org.jdbi.v3.core.HandleScope
import org.jdbi.v3.core.Jdbi
import org.jdbi.v3.core.kotlin.KotlinPlugin

/**
 * Opprett én instans per applikasjon og del den mellom komponentene.
 * Nestede kall på samme tråd deler handle og transaksjon; bare ytterste kall committer.
 * Blokken må være synkron. Ikke suspender, start parallelt arbeid eller la handle slippe ut.
 *
 * TODO: Her skjedde det en diskusjon. Vi bruker med vilje threadLocal scope handler her. Grunnen er at
 * CoroutineHandleScope er markert som eksperimentell når vi skrev dette, og vi vurderte risikoen
 * ved å bruke threadlocals og pålegge oss selv å ikke gjøre http-klienten til ktor, bruke await, suspend eller
 * andre corutine-induserende strukturer som mindre enn å bruke den eksperimentelle handleren.
 *
 * Om vi roter til det her må vi forvente transaksjonsfeil, lekkasje på transaksjoner og lekkasje
 * i databasetilkoblinger.
 */
class TransactionProvider(
    dataSource: DataSource,
) {
    private val jdbi =
        Jdbi
            .create(dataSource)
            .installPlugin(KotlinPlugin())
            .apply { handleScope = HandleScope.threadLocal() }

    fun <T> transaction(block: Handle.() -> T): T = jdbi.inTransaction<T, Exception> { it.block() }
}
