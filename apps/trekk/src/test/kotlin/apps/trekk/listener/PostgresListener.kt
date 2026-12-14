package apps.trekk.listener

import javax.sql.DataSource

import apps.trekk.config.PropertiesConfig
import apps.trekk.utils.SqlUtils.transaction
import com.zaxxer.hikari.HikariConfig
import com.zaxxer.hikari.HikariDataSource
import io.kotest.core.listeners.AfterEachListener
import io.kotest.core.listeners.BeforeSpecListener
import io.kotest.core.spec.Spec
import io.kotest.core.test.TestCase
import io.kotest.engine.test.TestResult
import libs.jdbc.migrate
import org.testcontainers.containers.PostgreSQLContainer
import org.testcontainers.containers.wait.strategy.Wait

object PostgresListener : BeforeSpecListener, AfterEachListener {
    private val testConfig = PropertiesConfig.config
    val container: PostgreSQLContainer<Nothing> =
        PostgreSQLContainer<Nothing>("postgres:18-alpine").apply {
            withReuse(false)
            withUsername(testConfig.property("postgres.username").getString())
            withPassword(testConfig.property("postgres.password").getString())
            withDatabaseName(testConfig.property("postgres.name").getString())
            waitingFor(Wait.defaultWaitStrategy())
            start()
        }

    val dataSource: DataSource by lazy {
        HikariDataSource(
            HikariConfig().apply {
                jdbcUrl = container.jdbcUrl
                username = container.username
                password = container.password
                minimumIdle = 0
            },
        )
    }

    override suspend fun beforeSpec(spec: Spec) {
        dataSource.migrate()
    }

    override suspend fun afterEach(
        testCase: TestCase,
        result: TestResult,
    ) {
        dataSource.transaction(readOnly = false) { handle ->
            val tables = mutableListOf<String>()
            tables +=
                handle
                    .createQuery("SELECT tablename FROM pg_tables WHERE schemaname='public' AND tablename <> 'flyway_schema_history'")
                    .map { resultSet, _ -> resultSet.getString("tablename") }
                    .list()

            if (tables.isNotEmpty()) {
                handle.createUpdate("TRUNCATE TABLE ${tables.joinToString(", ")} RESTART IDENTITY CASCADE").execute()
            }
        }
    }
}
