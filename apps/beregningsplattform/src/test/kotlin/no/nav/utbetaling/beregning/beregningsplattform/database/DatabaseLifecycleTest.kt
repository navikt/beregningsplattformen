package no.nav.utbetaling.beregning.beregningsplattform.database

import com.zaxxer.hikari.HikariDataSource
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.ktor.server.testing.testApplication

import no.nav.utbetaling.beregning.beregningsplattform.initializeDatabase

private const val STARTUP_FAILURE_SENTINEL = "beregningsplattform-test-oppstartsfeil"

class DatabaseLifecycleTest :
    FunSpec({
        val postgres = PostgresListener()
        extensions(postgres)

        test("lukker databasepoolen når applikasjonen stenges") {
            lateinit var dataSource: HikariDataSource

            testApplication {
                application {
                    dataSource = initializeDatabase(postgres.properties)
                }
                startApplication()

                dataSource.isClosed shouldBe false
                dataSource.connection.use { connection ->
                    connection.isValid(1) shouldBe true
                }
            }

            dataSource.isClosed shouldBe true
        }

        test("lukker databasepoolen når oppstarten feiler etter at poolen er opprettet") {
            lateinit var applicationDataSource: HikariDataSource

            val failure =
                shouldThrow<Exception> {
                    testApplication {
                        application {
                            applicationDataSource = initializeDatabase(postgres.properties)
                            error(STARTUP_FAILURE_SENTINEL)
                        }
                        startApplication()
                    }
                }

            generateSequence<Throwable>(failure) { it.cause }
                .any { it is IllegalStateException && it.message == STARTUP_FAILURE_SENTINEL } shouldBe true

            applicationDataSource.isClosed shouldBe true
        }
    })
