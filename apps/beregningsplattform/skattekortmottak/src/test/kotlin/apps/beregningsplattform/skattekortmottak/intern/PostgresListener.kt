package apps.beregningsplattform.skattekortmottak.intern

import com.zaxxer.hikari.HikariDataSource
import io.kotest.core.listeners.AfterSpecListener
import io.kotest.core.listeners.BeforeEachListener
import io.kotest.core.listeners.BeforeSpecListener
import io.kotest.core.spec.Spec
import io.kotest.core.test.TestCase
import libs.jdbc.Jdbc
import libs.jdbc.JdbcConfig
import libs.jdbc.migrate
import org.jdbi.v3.core.Jdbi
import org.testcontainers.containers.PostgreSQLContainer

internal class PostgresListener :
    BeforeSpecListener,
    BeforeEachListener,
    AfterSpecListener {
    private val container = PostgreSQLContainer<Nothing>("postgres:18-alpine")
    private var dataSource: HikariDataSource? = null

    lateinit var jdbi: Jdbi
        private set

    override suspend fun beforeSpec(spec: Spec) {
        container.start()
        val database =
            Jdbc.initialize(
                JdbcConfig(container.jdbcUrl, container.username, container.password),
            )
        dataSource = database
        database.migrate(schema = "skattekortmottak") {
            locations("classpath:db/migration/skattekortmottak")
        }
        jdbi = Jdbi.create(database)
    }

    override suspend fun beforeEach(testCase: TestCase) {
        jdbi.useHandle<Exception> { handle ->
            handle.execute(
                "TRUNCATE TABLE skattekortmottak.bestilling, skattekortmottak.forskuddstrekk, skattekortmottak.skattekort",
            )
        }
    }

    override suspend fun afterSpec(spec: Spec) {
        try {
            dataSource?.close()
        } finally {
            container.stop()
        }
    }
}

internal fun Jdbi.bestillinger(): List<Pair<String, Int>> =
    withHandle<List<Pair<String, Int>>, Exception> {
        it
            .createQuery("SELECT personident, inntektsaar FROM skattekortmottak.bestilling")
            .map { rs, _ -> rs.getString("personident") to rs.getInt("inntektsaar") }
            .list()
    }
