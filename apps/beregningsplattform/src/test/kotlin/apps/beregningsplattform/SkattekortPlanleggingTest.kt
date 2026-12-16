package apps.beregningsplattform

import java.sql.SQLException
import java.time.Duration
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import javax.sql.DataSource

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

import apps.beregningsplattform.config.Profile
import apps.beregningsplattform.database.PostgresListener
import com.github.kagkarlsson.scheduler.Scheduler
import com.github.kagkarlsson.scheduler.SchedulerClient
import com.github.kagkarlsson.scheduler.exceptions.TaskInstanceException
import com.github.kagkarlsson.scheduler.task.ExecutionComplete
import com.github.kagkarlsson.scheduler.task.Task
import com.github.kagkarlsson.scheduler.task.TaskInstance
import com.github.kagkarlsson.scheduler.task.helper.RecurringTask
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.ktor.server.application.ApplicationStopped
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import libs.jdbc.Jdbc
import libs.jdbc.JdbcConfig

internal class SkattekortPlanleggingTest :
    FunSpec({
        val postgres = PostgresListener()
        extension(postgres)

        test("utsending er av som standard og kan bare aktiveres i dev") {
            val aktivert = mapOf("SKATTEKORT_UTSENDING_AKTIVERT" to "true")
            skattekortUtsendingAktivert(Profile.DEV, emptyMap()) shouldBe false
            skattekortUtsendingAktivert(Profile.DEV, aktivert) shouldBe true
            skattekortUtsendingAktivert(Profile.PROD, aktivert) shouldBe false
            skattekortUtsendingAktivert(Profile.LOCAL, aktivert) shouldBe false
            skattekortUtsendingAktivert(Profile.TEST, aktivert) shouldBe false
        }

        test("bare planleggerens JDBC-spørringer og nettverkslesing har tidsgrenser") {
            val config = postgres.properties.toJdbcConfig()
            val urlMedParametere = JdbcConfig("${config.jdbcUrl}?socketTimeout=0&queryTimeout=0", config.username, config.password)
            Jdbc.initialize(urlMedParametere).use { appDataSource ->
                opprettPlanleggerDataSource(urlMedParametere).use { schedulerDataSource ->
                    schedulerDataSource.connection.use { connection ->
                        connection.networkTimeout shouldBe 3_000
                        connection.createStatement().use { statement ->
                            val feil = shouldThrow<SQLException> { statement.execute("SELECT pg_sleep(5)") }
                            feil.sqlState shouldBe "57014"
                        }
                    }
                }
                appDataSource.connection.use { connection ->
                    connection.networkTimeout shouldBe 0
                    connection.createStatement().use { it.queryTimeout shouldBe 0 }
                }
            }
        }

        test("periodisk tømming venter som standard ti minutter etter forrige kjøring") {
            val ferdig = Instant.parse("2026-12-16T10:00:00Z")
            SkattekortPlanlegging { }.use { plan ->
                plan.periodisk.schedule.getNextExecutionTime(ExecutionComplete.simulatedSuccess(ferdig)) shouldBe
                    ferdig.plus(Duration.ofMinutes(10))
            }
        }

        test("fast forsinkelse starter nye tømminger uten oppdrag") {
            val kjoeringer = LinkedBlockingQueue<Unit>()
            Jdbc.initialize(postgres.properties.toJdbcConfig()).use { dataSource ->
                migrerDatabaseplanlegger(dataSource)
                SkattekortPlanlegging(Duration.ofMillis(200)) { kjoeringer.add(Unit) }.use { plan ->
                    medPlanlegger(dataSource, plan.oppgaver + plan.periodisk, Duration.ofMillis(100)) { scheduler ->
                        scheduler.startMedPeriodiskeOppgaver(listOf(plan.periodisk))
                        plan.start(scheduler)
                        kjoeringer.poll(5, TimeUnit.SECONDS) shouldBe Unit
                        kjoeringer.poll(5, TimeUnit.SECONDS) shouldBe Unit
                    }
                }
            }
        }

        test("oppstart feiler når den periodiske oppgaven ikke kan registreres") {
            val config = postgres.properties.toJdbcConfig()
            Jdbc.initialize(config).use { dataSource ->
                migrerDatabaseplanlegger(dataSource)
                SkattekortPlanlegging { }.use { plan ->
                    dataSource.utenNyeOppgaver(plan.periodisk.name) {
                        opprettPlanleggerDataSource(config).use { schedulerDataSource ->
                            medPlanlegger(schedulerDataSource, plan.oppgaver + plan.periodisk) { scheduler ->
                                val hendelser = mutableListOf<String>()
                                val server =
                                    embeddedServer(Netty, port = 0) {
                                        monitor.subscribe(ApplicationStopped) {
                                            schedulerDataSource.close()
                                            hendelser.add("planleggerens pool lukket")
                                        }
                                        registrerDevLivssyklus(
                                            start = { scheduler.startMedPeriodiskeOppgaver(listOf(plan.periodisk)) },
                                            stopp = {
                                                plan.close()
                                                scheduler.stop()
                                                hendelser.add("planlegger stoppet")
                                            },
                                        )
                                    }
                                shouldThrow<TaskInstanceException> { server.start() }
                                hendelser shouldBe listOf("planlegger stoppet", "planleggerens pool lukket")
                                dataSource.isClosed shouldBe false
                            }
                        }
                    }
                }
            }
        }

        test("et nytt signal kan planlegge oppvåkning etter en feil ved registrering") {
            val feil = LinkedBlockingQueue<TaskInstanceException>()
            val toemt = LinkedBlockingQueue<Unit>()
            Jdbc.initialize(postgres.properties.toJdbcConfig()).use { dataSource ->
                migrerDatabaseplanlegger(dataSource)
                SkattekortPlanlegging { toemt.add(Unit) }.use { plan ->
                    medPlanlegger(dataSource, plan.oppgaver) { scheduler ->
                        scheduler.start()
                        val klient =
                            object : SchedulerClient by scheduler {
                                override fun <T> scheduleIfNotExists(
                                    taskInstance: TaskInstance<T>,
                                    executionTime: Instant,
                                ): Boolean =
                                    try {
                                        scheduler.scheduleIfNotExists(taskInstance, executionTime)
                                    } catch (e: TaskInstanceException) {
                                        feil.add(e)
                                        throw e
                                    }
                            }
                        try {
                            plan.start(klient)
                            dataSource.utenNyeOppgaver(plan.oppgaver.single().name) {
                                plan.signaliser()
                                (feil.poll(5, TimeUnit.SECONDS) != null) shouldBe true
                            }
                            plan.signaliser()
                            toemt.poll(5, TimeUnit.SECONDS) shouldBe Unit
                        } finally {
                            plan.close()
                        }
                    }
                }
            }
        }

        test("oppvåkning kjører før neste tidsstyrte tømming og samler signaler til én oppgave") {
            val kjoeringer = LinkedBlockingQueue<Unit>()
            val slipp = CompletableDeferred<Unit>()
            Jdbc.initialize(postgres.properties.toJdbcConfig()).use { dataSource ->
                migrerDatabaseplanlegger(dataSource)
                dataSource.connection.use { it.createStatement().use { statement -> statement.execute("TRUNCATE scheduler.scheduled_tasks") } }
                SkattekortPlanlegging(Duration.ofHours(1)) {
                    kjoeringer.add(Unit)
                    slipp.await()
                }.use { plan ->
                    medPlanlegger(dataSource, plan.oppgaver + plan.periodisk, Duration.ofHours(1)) { scheduler ->
                        try {
                            scheduler.startMedPeriodiskeOppgaver(listOf(plan.periodisk))
                            kjoeringer.poll(5, TimeUnit.SECONDS) shouldBe Unit
                            repeat(1_000) { plan.signaliser() }
                            plan.start(scheduler)
                            withTimeout(5_000) {
                                while (!oppvaakningPlukket(dataSource)) delay(25)
                            }
                            kjoeringer.poll(250, TimeUnit.MILLISECONDS) shouldBe null
                            dataSource.connection.use { connection ->
                                connection.createStatement().use { statement ->
                                    statement
                                        .executeQuery(
                                            """
                                            SELECT count(*), count(task_data)
                                            FROM scheduler.scheduled_tasks
                                            WHERE task_name = 'skattekort-utsending-oppvakning'
                                            """.trimIndent(),
                                        ).use {
                                            it.next() shouldBe true
                                            it.getInt(1) shouldBe 1
                                            it.getInt(2) shouldBe 0
                                        }
                                }
                            }
                            slipp.complete(Unit)
                            kjoeringer.poll(5, TimeUnit.SECONDS) shouldBe Unit
                            kjoeringer.poll(250, TimeUnit.MILLISECONDS) shouldBe null
                        } finally {
                            plan.close()
                        }
                    }
                }
            }
        }

        test("periodisk tømming tar oppdrag som kom etter engangsoppgavens siste sjekk") {
            val sjekkUtfoert = LinkedBlockingQueue<Unit>()
            val oppdragFunnet = LinkedBlockingQueue<Unit>()
            val planlagt = LinkedBlockingQueue<Boolean>()
            val slipp = CompletableDeferred<Unit>()
            val oppdragVenter = AtomicBoolean()
            Jdbc.initialize(postgres.properties.toJdbcConfig()).use { dataSource ->
                migrerDatabaseplanlegger(dataSource)
                dataSource.connection.use { it.createStatement().use { statement -> statement.execute("TRUNCATE scheduler.scheduled_tasks") } }
                SkattekortPlanlegging {
                    if (oppdragVenter.getAndSet(false)) oppdragFunnet.add(Unit)
                    sjekkUtfoert.add(Unit)
                    slipp.await()
                }.use { plan ->
                    medPlanlegger(dataSource, plan.oppgaver + plan.periodisk, Duration.ofMillis(100)) { scheduler ->
                        val periodisk = plan.periodisk.instance(RecurringTask.INSTANCE)
                        val nesteKjoering = Instant.now().plusSeconds(3).truncatedTo(ChronoUnit.SECONDS)
                        scheduler.scheduleIfNotExists(periodisk, nesteKjoering) shouldBe true
                        try {
                            scheduler.startMedPeriodiskeOppgaver(listOf(plan.periodisk))
                            scheduler
                                .getScheduledExecution(periodisk)
                                .orElseThrow()
                                .executionTime shouldBe nesteKjoering
                            val klient =
                                object : SchedulerClient by scheduler {
                                    override fun <T> scheduleIfNotExists(
                                        taskInstance: TaskInstance<T>,
                                        executionTime: Instant,
                                    ): Boolean = scheduler.scheduleIfNotExists(taskInstance, executionTime).also { planlagt.add(it) }
                                }
                            plan.start(klient)
                            plan.signaliser()
                            planlagt.poll(5, TimeUnit.SECONDS) shouldBe true
                            sjekkUtfoert.poll(5, TimeUnit.SECONDS) shouldBe Unit
                            oppdragVenter.set(true)
                            plan.signaliser()
                            planlagt.poll(5, TimeUnit.SECONDS) shouldBe false
                            slipp.complete(Unit)
                            oppdragFunnet.poll(5, TimeUnit.SECONDS) shouldBe Unit
                        } finally {
                            plan.close()
                        }
                    }
                }
            }
        }

        test("stopp av planlegging venter på at en aktiv tømming har avsluttet") {
            val startet = LinkedBlockingQueue<Unit>()
            val avsluttet = AtomicBoolean()
            Jdbc.initialize(postgres.properties.toJdbcConfig()).use { dataSource ->
                migrerDatabaseplanlegger(dataSource)
                SkattekortPlanlegging {
                    try {
                        startet.add(Unit)
                        awaitCancellation()
                    } finally {
                        withContext(NonCancellable) {
                            delay(100)
                            avsluttet.set(true)
                        }
                    }
                }.use { plan ->
                    medPlanlegger(dataSource, plan.oppgaver) { scheduler ->
                        try {
                            scheduler.start()
                            plan.start(scheduler)
                            plan.signaliser()
                            startet.poll(5, TimeUnit.SECONDS) shouldBe Unit
                        } finally {
                            plan.close()
                        }
                        avsluttet.get() shouldBe true
                        dataSource.isClosed shouldBe false
                    }
                }
            }
        }
    })

private inline fun medPlanlegger(
    dataSource: DataSource,
    oppgaver: List<Task<*>>,
    pollintervall: Duration = Duration.ofSeconds(1),
    test: (Scheduler) -> Unit,
) {
    val scheduler = konfigurerDatabaseplanlegger(dataSource, oppgaver, pollintervall).build()
    try {
        test(scheduler)
    } finally {
        scheduler.stop()
    }
}

private fun DataSource.utenNyeOppgaver(
    oppgave: String,
    test: () -> Unit,
) {
    connection.use { connection ->
        connection.createStatement().use { statement ->
            statement.execute("TRUNCATE scheduler.scheduled_tasks")
            statement.execute("ALTER TABLE scheduler.scheduled_tasks ADD CHECK (task_name <> '$oppgave')")
            try {
                test()
            } finally {
                statement.execute("ALTER TABLE scheduler.scheduled_tasks DROP CONSTRAINT scheduled_tasks_task_name_check")
            }
        }
    }
}

private fun oppvaakningPlukket(dataSource: DataSource): Boolean =
    dataSource.connection.use { connection ->
        connection.createStatement().use { statement ->
            statement
                .executeQuery(
                    "SELECT picked FROM scheduler.scheduled_tasks WHERE task_name = 'skattekort-utsending-oppvakning'",
                ).use { it.next() && it.getBoolean(1) }
        }
    }
