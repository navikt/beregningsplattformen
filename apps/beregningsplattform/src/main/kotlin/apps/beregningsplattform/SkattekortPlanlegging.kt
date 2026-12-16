package apps.beregningsplattform

import java.time.Duration
import java.time.Instant

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

import apps.beregningsplattform.config.Profile
import com.github.kagkarlsson.jdbc.SQLRuntimeException
import com.github.kagkarlsson.scheduler.SchedulerClient
import com.github.kagkarlsson.scheduler.exceptions.TaskInstanceException
import com.github.kagkarlsson.scheduler.task.helper.Tasks
import com.github.kagkarlsson.scheduler.task.schedule.Schedules
import libs.log.open

internal class SkattekortPlanlegging(
    periode: Duration = Duration.ofMinutes(10),
    private val toem: suspend () -> Unit,
) : AutoCloseable {
    private val livssyklus = SupervisorJob()
    private val signaler = Channel<Unit>(Channel.CONFLATED)
    private val laas = Mutex()
    val periodisk =
        Tasks.recurring("skattekort-utsending-periodisk", Schedules.fixedDelay(periode)).execute { _, _ ->
            kjoerToemming()
        }
    private val oppvaakning =
        Tasks.oneTime("skattekort-utsending-oppvakning").execute { _, _ -> kjoerToemming() }
    val oppgaver = listOf(oppvaakning)

    fun start(klient: SchedulerClient) {
        CoroutineScope(Dispatchers.IO + livssyklus).launch {
            for (signal in signaler) {
                try {
                    klient.scheduleIfNotExists(oppvaakning.instance("oppvakning"), Instant.now())
                } catch (_: SQLRuntimeException) {
                    loggFeiletOppvaakning()
                } catch (_: TaskInstanceException) {
                    loggFeiletOppvaakning()
                }
            }
        }
    }

    // Et signal kan falle bort hvis engangsoppgaven allerede finnes, også under tømming.
    // Den periodiske oppgaven plukker uansett opp forfalte oppdrag.
    fun signaliser() {
        signaler.trySend(Unit)
    }

    private fun loggFeiletOppvaakning() {
        open.warn("Kunne ikke planlegge oppvåkning for skattekort; periodisk utsending vil prøve igjen")
    }

    private fun kjoerToemming() {
        try {
            runBlocking(livssyklus) { laas.withLock { toem() } }
        } catch (e: CancellationException) {
            if (!livssyklus.isCancelled) throw e
        }
    }

    override fun close() {
        signaler.cancel()
        runBlocking { livssyklus.cancelAndJoin() }
    }
}

internal fun skattekortUtsendingAktivert(
    profile: Profile,
    config: Map<String, String>,
): Boolean = profile == Profile.DEV && config["SKATTEKORT_UTSENDING_AKTIVERT"]?.toBooleanStrictOrNull() == true
