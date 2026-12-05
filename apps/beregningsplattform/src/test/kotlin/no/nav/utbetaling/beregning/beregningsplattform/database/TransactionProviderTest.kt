package no.nav.utbetaling.beregning.beregningsplattform.database

import javax.sql.DataSource

import com.zaxxer.hikari.HikariDataSource
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import libs.jdbc.Jdbc
import libs.jdbc.JdbcConfig
import org.jdbi.v3.core.Handle
import org.testcontainers.containers.PostgreSQLContainer

import no.nav.utbetaling.beregning.beregningsplattform.TransactionProvider

class TransactionProviderTest :
    FunSpec({
        val postgres = PostgreSQLContainer<Nothing>("postgres:18-alpine")
        lateinit var dataSource: HikariDataSource
        lateinit var moduleTransaction: (Handle.() -> Unit) -> Unit
        lateinit var provider: TransactionProvider

        beforeSpec {
            postgres.start()
            dataSource = Jdbc.initialize(JdbcConfig(postgres.jdbcUrl, postgres.username, postgres.password))
            provider = TransactionProvider(dataSource)
            moduleTransaction = provider::transaction
            dataSource.connection.use { connection ->
                connection.createStatement().use { statement ->
                    statement.execute("CREATE TABLE transaction_provider_test (id INTEGER PRIMARY KEY)")
                }
            }
        }

        afterEach {
            dataSource.connection.use { connection ->
                connection.createStatement().use { statement ->
                    statement.execute("TRUNCATE TABLE transaction_provider_test")
                }
            }
        }

        afterSpec {
            dataSource.close()
            postgres.stop()
        }

        test("nestede modulkall deler handle og commit skjer etter ytre kall") {
            var ytreHandle: Handle? = null
            moduleTransaction {
                ytreHandle = this
                execute("INSERT INTO transaction_provider_test (id) VALUES (1)")

                moduleTransaction {
                    this shouldBe ytreHandle
                    execute("INSERT INTO transaction_provider_test (id) VALUES (2)")
                }

                dataSource.connection.use { connection ->
                    connection.createStatement().use { statement ->
                        statement.executeQuery("SELECT COUNT(*) FROM transaction_provider_test").use { result ->
                            result.next()
                            result.getInt(1) shouldBe 0
                        }
                    }
                }
            }

            rowCount(dataSource) shouldBe 2
        }

        test("feil ruller tilbake begge modulkall og neste transaksjon kan fullføres") {
            val feil = IllegalStateException("testfeil")

            shouldThrow<IllegalStateException> {
                moduleTransaction {
                    execute("INSERT INTO transaction_provider_test (id) VALUES (1)")
                    moduleTransaction {
                        execute("INSERT INTO transaction_provider_test (id) VALUES (2)")
                    }
                    throw feil
                }
            } shouldBe feil

            rowCount(dataSource) shouldBe 0
            moduleTransaction {
                execute("INSERT INTO transaction_provider_test (id) VALUES (3)")
            }
            rowCount(dataSource) shouldBe 1
        }

        test("transaksjonscallback kan returnere en typet verdi") {
            val typedTransaction: (Handle.() -> Int) -> Int = provider::transaction

            val result =
                typedTransaction {
                    execute("INSERT INTO transaction_provider_test (id) VALUES (1)")
                    createQuery("SELECT COUNT(*) FROM transaction_provider_test")
                        .mapTo(Int::class.java)
                        .one()
                }

            result shouldBe 1
            rowCount(dataSource) shouldBe 1
        }
    })

private fun rowCount(dataSource: DataSource): Int =
    dataSource.connection.use { connection ->
        connection.createStatement().use { statement ->
            statement.executeQuery("SELECT COUNT(*) FROM transaction_provider_test").use { result ->
                result.next()
                result.getInt(1)
            }
        }
    }
