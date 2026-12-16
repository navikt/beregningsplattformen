package apps.beregningsplattform.skattekort.intern

import java.sql.SQLException

import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

import io.micrometer.core.instrument.MeterRegistry
import org.jdbi.v3.core.Handle
import org.jdbi.v3.core.Jdbi
import org.jdbi.v3.core.JdbiException

internal class SkattekortUtsending(
    private val koe: SkattekortUtsendingskoe,
    private val send: suspend (SkattekortBestillingRequest) -> SkattekortSenderesultat,
    private val observer: (SkattekortUtsendingshendelse) -> Unit,
    private val tidskilde: TimeSource,
    meterRegistry: MeterRegistry? = null,
) : AutoCloseable {
    constructor(
        jdbi: Jdbi,
        klient: SkattekortKlient,
        observer: (SkattekortUtsendingshendelse) -> Unit = {},
        meterRegistry: MeterRegistry? = null,
    ) : this(JdbiSkattekortUtsendingskoe(jdbi), klient::sendUtenLogging, observer, TimeSource.Monotonic, meterRegistry)

    private val bryter = SkattekortUtsendingsbryter(tidskilde, observer, meterRegistry)

    override fun close() = bryter.close()

    /** Kjøres av én korutine per instans. Observatøren må være rask og tåle samtidige kall fra [koestatus]. */
    suspend fun toem() {
        val start = tidskilde.markNow()
        // Maks 100 ordre eller 10 sekunder per gang vi våkner.
        repeat(100) {
            currentCoroutineContext().ensureActive()
            if (start.elapsedNow() >= 10.seconds) return
            if (!bryter.proevAaReservere()) return
            if (!sendNeste()) return
        }
    }

    /** Samles separat fra sendeløkken. Null betyr at køstatus ikke kunne leses. */
    suspend fun koestatus(): SkattekortKoestatus? = databaseoperasjon(Databaseoperasjon.KOESTATUS) { koe.koestatus() }

    private suspend fun sendNeste(): Boolean {
        var registrert = false
        val (bestilling, utfall) =
            try {
                val bestilling = databaseoperasjon(Databaseoperasjon.PLUKK) { koe.plukk() } ?: return false
                currentCoroutineContext().ensureActive()
                val start = bryter.tidspunkt()
                val utfall = send(SkattekortBestillingRequest(bestilling.personident, bestilling.inntektsaar))
                currentCoroutineContext().ensureActive()
                registrert = true
                bryter.registrer(utfall, start)
                bestilling to utfall
            } finally {
                if (!registrert) bryter.frigiReservasjon()
            }
        observer(SkattekortUtsendingshendelse.Forsoek(utfall))
        return databaseoperasjon(Databaseoperasjon.KVITTER) {
            koe.kvitter(bestilling, sendt = utfall == SkattekortSenderesultat.SENDT)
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
    data class Forsoek(
        val utfall: SkattekortSenderesultat,
    ) : SkattekortUtsendingshendelse

    data class BryterAapnet(
        val utfall: SkattekortSenderesultat,
    ) : SkattekortUtsendingshendelse

    data class Databasefeil(
        val operasjon: Databaseoperasjon,
    ) : SkattekortUtsendingshendelse
}

internal enum class Databaseoperasjon(
    val metrikkverdi: String,
) {
    PLUKK("plukk"),
    KVITTER("kvitter"),
    KOESTATUS("k\u00f8status"),
}

internal interface SkattekortUtsendingskoe {
    suspend fun plukk(): PlukketSkattekortbestilling?

    suspend fun kvitter(
        bestilling: PlukketSkattekortbestilling,
        sendt: Boolean,
    )

    suspend fun koestatus(): SkattekortKoestatus
}

private class JdbiSkattekortUtsendingskoe(
    private val jdbi: Jdbi,
) : SkattekortUtsendingskoe {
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
