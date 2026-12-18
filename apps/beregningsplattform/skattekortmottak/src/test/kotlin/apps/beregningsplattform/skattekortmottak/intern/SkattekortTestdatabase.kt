package apps.beregningsplattform.skattekortmottak.intern

import com.zaxxer.hikari.HikariDataSource
import org.flywaydb.core.Flyway
import org.jdbi.v3.core.Jdbi
import org.testcontainers.containers.PostgreSQLContainer

internal class SkattekortTestdatabase : AutoCloseable {
    private val postgres = PostgreSQLContainer<Nothing>("postgres:18-alpine").also { it.start() }
    private val dataSource =
        HikariDataSource().apply {
            jdbcUrl = postgres.jdbcUrl
            username = postgres.username
            password = postgres.password
        }
    val jdbi: Jdbi = Jdbi.create(dataSource)

    fun migrer(tilVersjon: String = "latest") {
        Flyway
            .configure()
            .dataSource(dataSource)
            .schemas("skattekortmottak")
            .locations("classpath:db/migration/skattekortmottak")
            .target(tilVersjon)
            .load()
            .migrate()
    }

    fun toem() {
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

    override fun close() {
        try {
            dataSource.close()
        } finally {
            postgres.stop()
        }
    }
}
