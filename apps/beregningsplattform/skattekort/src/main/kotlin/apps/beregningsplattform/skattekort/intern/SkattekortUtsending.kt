package apps.beregningsplattform.skattekort.intern

import java.sql.SQLException

import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

import org.jdbi.v3.core.Handle
import org.jdbi.v3.core.Jdbi
import org.jdbi.v3.core.JdbiException

internal class SkattekortUtsending(
    private val kø: SkattekortUtsendingskø,
    private val send: suspend (SkattekortBestillingRequest) -> SkattekortSenderesultat,
    private val observer: (SkattekortUtsendingshendelse) -> Unit,
    tidskilde: TimeSource,
) {
    constructor(
        jdbi: Jdbi,
        klient: SkattekortKlient,
        observer: (SkattekortUtsendingshendelse) -> Unit = {},
    ) : this(JdbiSkattekortUtsendingskø(jdbi), klient::sendUtenLogging, observer, TimeSource.Monotonic)

    private val bryter = SkattekortUtsendingsbryter(tidskilde, observer)

    /** Kjøres av én korutine per instans. Observatøren må være rask og tåle samtidige kall fra [koestatus]. */
    suspend fun kjør() {
        while (true) {
            currentCoroutineContext().ensureActive()
            if (!bryter.prøvÅReservere()) {
                observer(SkattekortUtsendingshendelse.BryterHoppetOver)
                delay(bryter.ventetid())
            } else if (!sendNeste()) {
                delay(5.seconds)
            }
        }
    }

    /** Samles separat fra sendeløkken. Null betyr at køstatus ikke kunne leses. */
    suspend fun koestatus(): SkattekortKoestatus? = databaseoperasjon(Databaseoperasjon.KØSTATUS) { kø.koestatus() }

    private suspend fun sendNeste(): Boolean {
        var registrert = false
        val (bestilling, utfall) =
            try {
                val bestilling = databaseoperasjon(Databaseoperasjon.PLUKK) { kø.plukk() } ?: return false
                currentCoroutineContext().ensureActive()
                bryter.startForsøk()
                val start = bryter.tidspunkt()
                val utfall = send(SkattekortBestillingRequest(bestilling.personident, bestilling.inntektsaar))
                currentCoroutineContext().ensureActive()
                registrert = true
                bryter.registrer(utfall, start)
                bestilling to utfall
            } finally {
                if (!registrert) bryter.frigiReservasjon()
            }
        observer(SkattekortUtsendingshendelse.Forsøk(utfall))
        return databaseoperasjon(Databaseoperasjon.KVITTER) {
            kø.kvitter(bestilling, sendt = utfall == SkattekortSenderesultat.SENDT)
        } != null
    }

    private suspend fun <T> databaseoperasjon(
        operasjon: Databaseoperasjon,
        blokk: suspend () -> T,
    ): T? =
        try {
            blokk()
        } catch (e: Exception) {
            if (e !is JdbiException && e !is SQLException) throw e
            currentCoroutineContext().ensureActive()
            observer(SkattekortUtsendingshendelse.Databasefeil(operasjon))
            null
        }
}

internal sealed interface SkattekortUtsendingshendelse {
    data class Forsøk(
        val utfall: SkattekortSenderesultat,
    ) : SkattekortUtsendingshendelse

    data class Brytertilstand(
        val tilstand: Tilstand,
    ) : SkattekortUtsendingshendelse

    data class BryterÅpnet(
        val utfall: SkattekortSenderesultat,
    ) : SkattekortUtsendingshendelse

    data object BryterHoppetOver : SkattekortUtsendingshendelse

    data class Databasefeil(
        val operasjon: Databaseoperasjon,
    ) : SkattekortUtsendingshendelse
}

internal enum class Databaseoperasjon {
    PLUKK,
    KVITTER,
    KØSTATUS,
}

internal interface SkattekortUtsendingskø {
    suspend fun plukk(): PlukketSkattekortbestilling?

    suspend fun kvitter(
        bestilling: PlukketSkattekortbestilling,
        sendt: Boolean,
    )

    suspend fun koestatus(): SkattekortKoestatus
}

private class JdbiSkattekortUtsendingskø(
    private val jdbi: Jdbi,
) : SkattekortUtsendingskø {
    override suspend fun plukk(): PlukketSkattekortbestilling? = transaksjon(SkattekortBestillingRepository::plukk)

    override suspend fun kvitter(
        bestilling: PlukketSkattekortbestilling,
        sendt: Boolean,
    ) {
        transaksjon { handle ->
            if (sendt) {
                SkattekortBestillingRepository.markerSendt(handle, bestilling)
            } else {
                SkattekortBestillingRepository.utsett(handle, bestilling)
            }
        }
    }

    override suspend fun koestatus(): SkattekortKoestatus = transaksjon(SkattekortBestillingRepository::koestatus)

    private suspend fun <T> transaksjon(blokk: (Handle) -> T): T =
        withContext(Dispatchers.IO) {
            jdbi.withHandle<T, SQLException> { handle ->
                val connection = handle.connection
                val forrigeNettverksgrense = connection.networkTimeout
                // Dekker også commit/rollback hvis serveren ikke svarer.
                connection.setNetworkTimeout(Runnable::run, 5_000)
                try {
                    handle.inTransaction<T, JdbiException> {
                        it.execute("SET LOCAL statement_timeout = '3s'")
                        blokk(it)
                    }
                } finally {
                    if (!connection.isClosed) connection.setNetworkTimeout(Runnable::run, forrigeNettverksgrense)
                }
            }
        }
}
