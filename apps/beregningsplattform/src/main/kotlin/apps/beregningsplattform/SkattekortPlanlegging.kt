package apps.beregningsplattform

import java.sql.SQLException
import java.time.LocalDateTime
import javax.sql.DataSource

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
import libs.log.open
import org.jdbi.v3.core.Jdbi
import org.jdbi.v3.core.JdbiException

import no.nav.beregning.task.Task
import no.nav.beregning.task.TaskInput
import no.nav.beregning.task.TaskRegistry
import no.nav.beregning.task.TaskRepository
import no.nav.beregning.task.TaskRunner
import no.nav.beregning.task.TaskType
import no.nav.beregning.task.cron.CronExpression

internal class SkattekortPlanlegging(
    dataSource: DataSource,
    toem: suspend () -> Unit,
) : AutoCloseable {
    private val jdbi = Jdbi.create(dataSource)
    private val livssyklus = SupervisorJob()
    private val signaler = Channel<Unit>(Channel.CONFLATED)
    private val toemmelaas = Mutex()
    private val toemSerielt: () -> Unit = {
        try {
            runBlocking(livssyklus) { toemmelaas.withLock { toem() } }
        } catch (e: CancellationException) {
            if (!livssyklus.isCancelled) throw e
        }
    }
    private val cron = CronExpression.create("0 */10 * * * *")
    private val periodisk =
        ToemmeTask("skattekort-utsending-periodisk", toemSerielt, cron)
    private val oppvaakning = ToemmeTask("skattekort-utsending-oppvakning", toemSerielt)
    private val runner =
        TaskRunner(
            dataSource,
            TaskRegistry(listOf(periodisk, oppvaakning)),
            antallWorkere = 1,
            batchStorrelse = 1,
        )

    fun start() {
        planlegg(periodisk, cron.nextLocalDateTimeAfter(LocalDateTime.now()))
        runner.start()
        CoroutineScope(Dispatchers.IO + livssyklus).launch {
            for (signal in signaler) {
                try {
                    planlegg(oppvaakning, LocalDateTime.now())
                } catch (_: JdbiException) {
                    loggFeiletOppvaakning()
                } catch (_: SQLException) {
                    loggFeiletOppvaakning()
                }
            }
        }
    }

    fun signaliser() {
        signaler.trySend(Unit)
    }

    private fun planlegg(
        task: ToemmeTask,
        tidspunkt: LocalDateTime,
    ) {
        jdbi.useTransaction<SQLException> { handle ->
            TaskRepository(handle).leggTilHvisIngenAktiv(
                TaskInput(type = task.type, payload = "", nesteKjoring = tidspunkt, unikNoekkel = task.type),
            )
        }
    }

    private fun loggFeiletOppvaakning() {
        open.warn("Kunne ikke planlegge oppvåkning for skattekort; periodisk utsending vil prøve igjen")
    }

    override fun close() {
        signaler.cancel()
        runBlocking { livssyklus.cancelAndJoin() }
        runner.stop()
    }
}

private class ToemmeTask(
    override val type: String,
    private val toem: () -> Unit,
    override val cron: CronExpression? = null,
) : TaskType {
    override val navn = type
    override val beskrivelse = "Tømmer køen med ventende skattekortbestillinger"
    override val utforUtenTransaksjon = true
    override val retries = 1

    override fun konstruer() = Task { toem() }
}

internal fun skattekortUtsendingAktivert(
    profile: Profile,
    config: Map<String, String>,
): Boolean = profile == Profile.DEV && config["SKATTEKORT_UTSENDING_AKTIVERT"]?.toBooleanStrictOrNull() == true
