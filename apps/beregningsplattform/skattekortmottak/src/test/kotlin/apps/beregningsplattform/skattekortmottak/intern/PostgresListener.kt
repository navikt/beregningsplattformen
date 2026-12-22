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
    AfterSpecListener,
    AutoCloseable {
    private val postgres = PostgreSQLContainer<Nothing>("postgres:18-alpine")
    private lateinit var dataSource: HikariDataSource
    lateinit var jdbi: Jdbi
        private set

    override suspend fun beforeSpec(spec: Spec) {
        start()
        migrer()
    }

    fun start() {
        postgres.start()
        dataSource = Jdbc.initialize(JdbcConfig(postgres.jdbcUrl, postgres.username, postgres.password))
        jdbi = Jdbi.create(dataSource)
    }

    fun migrer(tilVersjon: String = "latest") {
        dataSource.migrate(schema = "skattekortmottak") {
            locations("classpath:db/migration/skattekortmottak")
            target(tilVersjon)
        }
    }

    override suspend fun beforeEach(testCase: TestCase) {
        jdbi.useHandle<Exception> {
            it.execute("TRUNCATE TABLE skattekortmottak.bestilling, skattekortmottak.forskuddstrekk, skattekortmottak.skattekort")
        }
    }

    fun bestillinger(): List<Pair<String, Int>> =
        jdbi.withHandle<List<Pair<String, Int>>, Exception> {
            it
                .createQuery("SELECT personident, inntektsaar FROM skattekortmottak.bestilling")
                .map { rs, _ -> rs.getString("personident") to rs.getInt("inntektsaar") }
                .list()
        }

    override suspend fun afterSpec(spec: Spec) = close()

    override fun close() {
        try {
            if (::dataSource.isInitialized) dataSource.close()
        } finally {
            postgres.stop()
        }
    }
}
