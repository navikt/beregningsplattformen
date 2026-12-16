package apps.beregningsplattform

import java.time.Duration
import java.time.Instant
import javax.sql.DataSource

import com.github.kagkarlsson.scheduler.Scheduler
import com.github.kagkarlsson.scheduler.task.Task
import com.github.kagkarlsson.scheduler.task.helper.RecurringTask
import com.zaxxer.hikari.HikariDataSource
import libs.jdbc.Jdbc
import libs.jdbc.JdbcConfig
import libs.jdbc.migrate

internal fun konfigurerDatabaseplanlegger(
    dataSource: DataSource,
    oppgaver: List<Task<*>>,
    pollintervall: Duration = Duration.ofSeconds(1),
) = Scheduler
    .create(dataSource, oppgaver)
    .tableName("scheduler.scheduled_tasks")
    .enableImmediateExecution()
    .pollingInterval(pollintervall)
    .heartbeatInterval(Duration.ofSeconds(10))
    .threads(4)
    .shutdownMaxWait(Duration.ofSeconds(10))

internal fun Scheduler.startMedPeriodiskeOppgaver(periodiskeOppgaver: List<RecurringTask<*>>) {
    // Scheduler.start() logger feil fra .startTasks() og starter likevel.
    periodiskeOppgaver.forEach {
        scheduleIfNotExists(it.instance(RecurringTask.INSTANCE), it.schedule.getInitialExecutionTime(Instant.now()))
    }
    start()
}

internal fun opprettPlanleggerDataSource(config: JdbcConfig): HikariDataSource {
    val skilletegn = if ('?' in config.jdbcUrl) '&' else '?'
    // PostgreSQL-driveren lar URL-parametere overstyre properties. Legg grensene sist på bare planleggerens URL.
    val jdbcUrl = "${config.jdbcUrl}${skilletegn}connectTimeout=2&loginTimeout=3&socketTimeout=3&queryTimeout=2&cancelSignalTimeout=1"
    return Jdbc.initialize(JdbcConfig(jdbcUrl, config.username, config.password)) {
        poolName = "databaseplanlegger"
    }
}

internal fun migrerDatabaseplanlegger(dataSource: DataSource) {
    dataSource.migrate(schema = "scheduler") {
        locations("classpath:db/migration/scheduler")
    }
}
