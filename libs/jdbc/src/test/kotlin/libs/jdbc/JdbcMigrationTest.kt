package libs.jdbc

import java.nio.file.Files
import java.nio.file.Path
import java.util.Comparator
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit.MILLISECONDS
import java.util.concurrent.TimeUnit.SECONDS
import java.util.concurrent.TimeoutException
import javax.sql.DataSource

import com.zaxxer.hikari.HikariDataSource
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import org.flywaydb.core.api.FlywayException
import org.flywaydb.core.api.callback.Callback
import org.flywaydb.core.api.callback.Context
import org.flywaydb.core.api.callback.Event
import org.flywaydb.core.api.exception.FlywayValidateException
import org.flywaydb.core.api.output.MigrateResult
import org.testcontainers.containers.PostgreSQLContainer

private const val FIRST_SCHEMA = "jdbc_test_first"
private const val SECOND_SCHEMA = "jdbc_test_second"
private const val RETRY_SCHEMA = "jdbc_test_retry"
private const val CHECKSUM_SCHEMA = "jdbc_test_checksum"
private const val CONCURRENT_SCHEMA = "jdbc_test_concurrent"
private const val MISSING_LOCATION_SCHEMA = "jdbc_test_missing_location"
private const val INVALID_NAME_SCHEMA = "jdbc_test_invalid_name"
private const val DUPLICATE_VERSION_SCHEMA = "jdbc_test_duplicate_version"
private const val MISSING_PREVIOUS_SCHEMA = "jdbc_test_missing_previous"
private const val MARKER_TABLE = "migration_marker"
private val TEST_SCHEMAS =
    listOf(
        FIRST_SCHEMA,
        SECOND_SCHEMA,
        RETRY_SCHEMA,
        CHECKSUM_SCHEMA,
        CONCURRENT_SCHEMA,
        MISSING_LOCATION_SCHEMA,
        INVALID_NAME_SCHEMA,
        DUPLICATE_VERSION_SCHEMA,
        MISSING_PREVIOUS_SCHEMA,
    )

class JdbcMigrationTest :
    FunSpec({
        val postgres = PostgreSQLContainer<Nothing>("postgres:18-alpine")
        lateinit var dataSource: HikariDataSource
        var dataSourceInitialized = false

        beforeSpec {
            postgres.start()
        }

        beforeEach {
            dataSourceInitialized = false
            dataSource =
                Jdbc.initialize(
                    JdbcConfig(
                        jdbcUrl = postgres.jdbcUrl,
                        username = postgres.username,
                        password = postgres.password,
                    ),
                )
            dataSourceInitialized = true
        }

        afterEach {
            if (dataSourceInitialized) {
                try {
                    cleanTestSchemas(dataSource)
                } finally {
                    dataSource.close()
                }
            }
        }

        afterSpec {
            postgres.stop()
        }

        test("standardmigreringen i public kjøres én gang og hopper over gjentakelsen") {
            val firstResult = dataSource.migrate()
            val repeatedResult = dataSource.migrate()

            firstResult.migrationsExecuted shouldBe 1
            repeatedResult.migrationsExecuted shouldBe 0
            markerValues(dataSource, "public", "jdbc_default_marker") shouldBe listOf("default-marker")
            migrationVersions(dataSource, "public") shouldBe listOf("1")
        }

        test("oppgraderer fra V1 til V2 uten å miste eksisterende rader") {
            dataSource
                .migrate(FIRST_SCHEMA) {
                    locations("classpath:db/fixtures/first")
                    target("1")
                }.migrationsExecuted shouldBe 1
            insertMarker(dataSource, FIRST_SCHEMA, "added-before-v2")

            val result =
                dataSource.migrate(FIRST_SCHEMA) {
                    locations("classpath:db/fixtures/first")
                }

            result.migrationsExecuted shouldBe 1
            markerRows(dataSource, FIRST_SCHEMA) shouldBe
                listOf(
                    MarkerRow("first-marker", "created"),
                    MarkerRow("added-before-v2", "created"),
                )
            migrationVersions(dataSource, FIRST_SCHEMA) shouldBe listOf("1", "2")
        }

        test("holder data og historikk adskilt mellom migreringsskjemaer") {
            dataSource
                .migrate(FIRST_SCHEMA) {
                    locations("classpath:db/fixtures/first")
                }.migrationsExecuted shouldBe 2
            dataSource
                .migrate(SECOND_SCHEMA) {
                    locations("classpath:db/fixtures/second")
                }.migrationsExecuted shouldBe 1

            markerValues(dataSource, FIRST_SCHEMA) shouldBe listOf("first-marker")
            markerValues(dataSource, SECOND_SCHEMA) shouldBe listOf("second-marker")
            migrationVersions(dataSource, FIRST_SCHEMA) shouldBe listOf("1", "2")
            migrationVersions(dataSource, SECOND_SCHEMA) shouldBe listOf("1")
        }

        test("ruller tilbake en ugyldig V2 og prøver bare V2 på nytt") {
            withMigrations(
                "V1__create_marker.sql" to MARKER_MIGRATION,
                "V2__add_retry_status.sql" to
                    """
                    ALTER TABLE migration_marker ADD COLUMN retry_status TEXT;
                    THIS IS NOT VALID SQL;
                    """.trimIndent(),
            ) { directory ->
                shouldThrow<FlywayException> {
                    dataSource.migrate(RETRY_SCHEMA) {
                        locations("filesystem:$directory")
                    }
                }

                markerValues(dataSource, RETRY_SCHEMA) shouldBe listOf("existing-marker")
                migrationVersions(dataSource, RETRY_SCHEMA) shouldBe listOf("1")
                hasColumn(dataSource, RETRY_SCHEMA, MARKER_TABLE, "retry_status") shouldBe false

                Files.writeString(
                    directory.resolve("V2__add_retry_status.sql"),
                    "ALTER TABLE migration_marker ADD COLUMN retry_status TEXT;",
                )
                val retryResult =
                    dataSource.migrate(RETRY_SCHEMA) {
                        locations("filesystem:$directory")
                    }

                retryResult.migrationsExecuted shouldBe 1
                markerValues(dataSource, RETRY_SCHEMA) shouldBe listOf("existing-marker")
                migrationVersions(dataSource, RETRY_SCHEMA) shouldBe listOf("1", "2")
                hasColumn(dataSource, RETRY_SCHEMA, MARKER_TABLE, "retry_status") shouldBe true
            }
        }

        test("avviser endret migrering uten å endre data eller skjema") {
            withMigrations("V1__create_marker.sql" to MARKER_MIGRATION) { directory ->
                dataSource
                    .migrate(CHECKSUM_SCHEMA) {
                        locations("filesystem:$directory")
                    }.migrationsExecuted shouldBe 1
                Files.writeString(
                    directory.resolve("V1__create_marker.sql"),
                    Files.readString(directory.resolve("V1__create_marker.sql")) +
                        "\nCREATE TABLE checksum_added_marker (id INT PRIMARY KEY);\n",
                )

                shouldThrow<FlywayValidateException> {
                    dataSource.migrate(CHECKSUM_SCHEMA) {
                        locations("filesystem:$directory")
                    }
                }

                markerValues(dataSource, CHECKSUM_SCHEMA) shouldBe listOf("existing-marker")
                migrationVersions(dataSource, CHECKSUM_SCHEMA) shouldBe listOf("1")
                hasTable(dataSource, CHECKSUM_SCHEMA, "checksum_added_marker") shouldBe false
            }
        }

        test("avviser migrering fra en mappe som ikke finnes") {
            shouldThrow<FlywayException> {
                dataSource.migrate(MISSING_LOCATION_SCHEMA) {
                    locations("classpath:db/fixtures/missing")
                }
            }
        }

        test("avviser migreringsfil uten dobbelt understrek") {
            withMigrations("V1_create_marker.sql" to MARKER_MIGRATION) { directory ->
                shouldThrow<FlywayException> {
                    dataSource.migrate(INVALID_NAME_SCHEMA) {
                        locations("filesystem:$directory")
                    }
                }

                hasTable(dataSource, INVALID_NAME_SCHEMA, MARKER_TABLE) shouldBe false
            }
        }

        test("avviser migreringer med samme versjon før de kjører") {
            withMigrations(
                "V1__first.sql" to "CREATE TABLE first_marker (id INT PRIMARY KEY);",
                "V1__second.sql" to "CREATE TABLE second_marker (id INT PRIMARY KEY);",
            ) { directory ->
                shouldThrow<FlywayException> {
                    dataSource.migrate(DUPLICATE_VERSION_SCHEMA) {
                        locations("filesystem:$directory")
                    }
                }

                hasTable(dataSource, DUPLICATE_VERSION_SCHEMA, "first_marker") shouldBe false
                hasTable(dataSource, DUPLICATE_VERSION_SCHEMA, "second_marker") shouldBe false
            }
        }

        test("avviser manglende tidligere migrering uten å endre data eller historikk") {
            withMigrations(
                "V1__create_marker.sql" to MARKER_MIGRATION,
                "V2__add_status.sql" to "ALTER TABLE migration_marker ADD COLUMN status TEXT;",
            ) { directory ->
                dataSource
                    .migrate(MISSING_PREVIOUS_SCHEMA) {
                        locations("filesystem:$directory")
                    }.migrationsExecuted shouldBe 2
                val valuesBeforeValidation = markerValues(dataSource, MISSING_PREVIOUS_SCHEMA)
                val versionsBeforeValidation = migrationVersions(dataSource, MISSING_PREVIOUS_SCHEMA)
                Files.delete(directory.resolve("V1__create_marker.sql"))

                shouldThrow<FlywayValidateException> {
                    dataSource.migrate(MISSING_PREVIOUS_SCHEMA) {
                        locations("filesystem:$directory")
                    }
                }

                markerValues(dataSource, MISSING_PREVIOUS_SCHEMA) shouldBe valuesBeforeValidation
                migrationVersions(dataSource, MISSING_PREVIOUS_SCHEMA) shouldBe versionsBeforeValidation
            }
        }

        test("kjører V2 én gang når to migreringer starter samtidig") {
            val firstDataSource = migrationDataSource(postgres)
            val secondDataSource = migrationDataSource(postgres)
            val executor = Executors.newFixedThreadPool(2)
            val firstEnteredV2 = CountDownLatch(1)
            val releaseFirstV2 = CountDownLatch(1)
            val secondReachedMigrate = CountDownLatch(1)

            try {
                firstDataSource
                    .migrate(CONCURRENT_SCHEMA) {
                        locations("classpath:db/fixtures/first")
                        target("1")
                    }.migrationsExecuted shouldBe 1

                val first =
                    executor.submit<MigrateResult> {
                        firstDataSource.migrate(CONCURRENT_SCHEMA) {
                            locations("classpath:db/fixtures/first")
                            callbacks(
                                MigrationLatchCallback(Event.BEFORE_EACH_MIGRATE) {
                                    firstEnteredV2.countDown()
                                    check(releaseFirstV2.await(30, SECONDS)) {
                                        "Tidsfristen for å frigi første V2-migrering gikk ut"
                                    }
                                },
                            )
                        }
                    }

                check(firstEnteredV2.await(30, SECONDS)) {
                    "Første migreringsinstans startet ikke V2 innen tidsfristen"
                }
                val second =
                    executor.submit<MigrateResult> {
                        secondDataSource.migrate(CONCURRENT_SCHEMA) {
                            locations("classpath:db/fixtures/first")
                            callbacks(
                                MigrationLatchCallback(Event.BEFORE_MIGRATE) {
                                    secondReachedMigrate.countDown()
                                },
                            )
                        }
                    }

                check(secondReachedMigrate.await(30, SECONDS)) {
                    "Andre migreringsinstans startet ikke innen tidsfristen"
                }
                shouldThrow<TimeoutException> {
                    second.get(500, MILLISECONDS)
                }
                releaseFirstV2.countDown()

                first.get(30, SECONDS).migrationsExecuted shouldBe 1
                second.get(30, SECONDS).migrationsExecuted shouldBe 0
                markerRows(dataSource, CONCURRENT_SCHEMA) shouldBe
                    listOf(MarkerRow("first-marker", "created"))
                migrationVersions(dataSource, CONCURRENT_SCHEMA) shouldBe listOf("1", "2")
            } finally {
                releaseFirstV2.countDown()
                executor.shutdownNow()
                executor.awaitTermination(30, SECONDS)
                firstDataSource.close()
                secondDataSource.close()
            }
        }
    })

private const val MARKER_MIGRATION =
    """
    CREATE TABLE migration_marker (id BIGSERIAL PRIMARY KEY, marker_value TEXT NOT NULL);
    INSERT INTO migration_marker (marker_value) VALUES ('existing-marker');
    """

private data class MarkerRow(
    val value: String,
    val status: String,
)

private class MigrationLatchCallback(
    private val callbackEvent: Event,
    private val action: () -> Unit,
) : Callback {
    override fun supports(
        event: Event,
        context: Context?,
    ): Boolean = event == callbackEvent

    override fun canHandleInTransaction(
        event: Event,
        context: Context,
    ): Boolean = true

    override fun handle(
        event: Event,
        context: Context,
    ) {
        action()
    }

    override fun getCallbackName(): String = "test-$callbackEvent"
}

private fun migrationDataSource(postgres: PostgreSQLContainer<Nothing>): HikariDataSource =
    Jdbc.initialize(
        JdbcConfig(
            jdbcUrl = postgres.jdbcUrl,
            username = postgres.username,
            password = postgres.password,
        ),
    )

private fun cleanTestSchemas(dataSource: DataSource) {
    dataSource.connection.use { connection ->
        connection.createStatement().use { statement ->
            TEST_SCHEMAS.forEach { schema ->
                statement.execute("DROP SCHEMA IF EXISTS \"$schema\" CASCADE")
            }
            statement.execute("DROP TABLE IF EXISTS public.jdbc_default_marker CASCADE")
            statement.execute("DROP TABLE IF EXISTS public.flyway_schema_history CASCADE")
        }
    }
}

private fun withMigrations(
    vararg migrations: Pair<String, String>,
    operation: (Path) -> Unit,
) {
    val directory = Files.createTempDirectory("jdbc-migrations")
    try {
        migrations.forEach { (name, sql) ->
            Files.writeString(directory.resolve(name), sql)
        }
        operation(directory)
    } finally {
        Files.walk(directory).use { paths ->
            paths.sorted(Comparator.reverseOrder()).forEach(Files::delete)
        }
    }
}

private fun markerRows(
    dataSource: DataSource,
    schema: String,
): List<MarkerRow> =
    dataSource.connection.use { connection ->
        connection.createStatement().use { statement ->
            statement
                .executeQuery("SELECT marker_value, status FROM \"$schema\".$MARKER_TABLE ORDER BY id")
                .use { result ->
                    buildList {
                        while (result.next()) {
                            add(MarkerRow(result.getString("marker_value"), result.getString("status")))
                        }
                    }
                }
        }
    }

private fun markerValues(
    dataSource: DataSource,
    schema: String,
): List<String> = markerValues(dataSource, schema, MARKER_TABLE)

private fun markerValues(
    dataSource: DataSource,
    schema: String,
    table: String,
): List<String> =
    dataSource.connection.use { connection ->
        connection.createStatement().use { statement ->
            statement
                .executeQuery("SELECT marker_value FROM \"$schema\".$table ORDER BY id")
                .use { result ->
                    buildList {
                        while (result.next()) {
                            add(result.getString("marker_value"))
                        }
                    }
                }
        }
    }

private fun insertMarker(
    dataSource: DataSource,
    schema: String,
    value: String,
) {
    dataSource.connection.use { connection ->
        connection
            .prepareStatement("INSERT INTO \"$schema\".$MARKER_TABLE (marker_value) VALUES (?)")
            .use { statement ->
                statement.setString(1, value)
                statement.executeUpdate() shouldBe 1
            }
    }
}

private fun hasTable(
    dataSource: DataSource,
    schema: String,
    table: String,
): Boolean =
    dataSource.connection.use { connection ->
        connection.metaData.getTables(null, schema, table, arrayOf("TABLE")).use { result ->
            result.next()
        }
    }

private fun hasColumn(
    dataSource: DataSource,
    schema: String,
    table: String,
    column: String,
): Boolean =
    dataSource.connection.use { connection ->
        connection
            .prepareStatement(
                "SELECT EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema = ? AND table_name = ? AND column_name = ?)",
            ).use { statement ->
                statement.setString(1, schema)
                statement.setString(2, table)
                statement.setString(3, column)
                statement.executeQuery().use { result ->
                    result.next()
                    result.getBoolean(1)
                }
            }
    }

private fun migrationVersions(
    dataSource: DataSource,
    schema: String,
): List<String> =
    dataSource.connection.use { connection ->
        connection.createStatement().use { statement ->
            statement
                .executeQuery(
                    "SELECT version FROM \"$schema\".flyway_schema_history WHERE version IS NOT NULL ORDER BY installed_rank",
                ).use { result ->
                    buildList {
                        while (result.next()) {
                            add(result.getString("version"))
                        }
                    }
                }
        }
    }
