package apps.beregningsplattform.skattekort.intern

import java.sql.DriverManager
import java.util.Properties

import com.zaxxer.hikari.HikariDataSource
import org.flywaydb.core.Flyway
import org.jdbi.v3.core.Jdbi
import org.testcontainers.containers.PostgreSQLContainer

internal class SkattekortTestdatabase(
    konfigurer: HikariDataSource.() -> Unit = {},
) : AutoCloseable {
    private val postgres = PostgreSQLContainer<Nothing>("postgres:18-alpine").also { it.start() }
    val dataSource =
        HikariDataSource().apply {
            jdbcUrl = postgres.jdbcUrl
            username = postgres.username
            password = postgres.password
            konfigurer()
        }
    val jdbi: Jdbi = Jdbi.create(dataSource)

    fun jdbiMedEnkelProtokoll(): Jdbi =
        Jdbi.create {
            DriverManager.getConnection(
                postgres.jdbcUrl,
                Properties().apply {
                    setProperty("user", postgres.username)
                    setProperty("password", postgres.password)
                    setProperty("preferQueryMode", "simple")
                },
            )
        }

    fun migrer(tilVersjon: String = "latest") {
        Flyway
            .configure()
            .dataSource(postgres.jdbcUrl, postgres.username, postgres.password)
            .schemas("skattekort")
            .locations("classpath:db/migration/skattekort")
            .target(tilVersjon)
            .load()
            .migrate()
    }

    fun toem() {
        jdbi.useHandle<Exception> {
            it.execute("TRUNCATE TABLE skattekort.bestilling, skattekort.forskuddstrekk, skattekort.skattekort")
        }
    }

    fun bestillinger(): List<Pair<String, Int>> =
        jdbi.withHandle<List<Pair<String, Int>>, Exception> {
            it
                .createQuery("SELECT personident, inntektsaar FROM skattekort.bestilling")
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
