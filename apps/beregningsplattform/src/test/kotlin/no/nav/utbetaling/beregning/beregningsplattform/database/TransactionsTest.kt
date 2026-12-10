package no.nav.utbetaling.beregning.beregningsplattform.database

import javax.sql.DataSource

import com.zaxxer.hikari.HikariDataSource
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import libs.jdbc.Jdbc
import libs.jdbc.JdbcConfig
import libs.jdbc.JdbiTransactions
import libs.jdbc.Transactions
import org.testcontainers.containers.PostgreSQLContainer

class TransactionsTest :
    FunSpec({
        val postgres = PostgreSQLContainer<Nothing>("postgres:18-alpine")
        lateinit var dataSource: HikariDataSource
        lateinit var transactions: JdbiTransactions

        beforeSpec {
            postgres.start()
            dataSource = Jdbc.initialize(JdbcConfig(postgres.jdbcUrl, postgres.username, postgres.password))
            transactions = JdbiTransactions(dataSource)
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
            try {
                dataSource.close()
            } finally {
                postgres.stop()
            }
        }

        test("nestede modulkall deler handle og commit skjer etter ytre kall") {
            transactions.transaction {
                val ytreHandle = Transactions.currentTransaction()
                ytreHandle.execute("INSERT INTO transaction_provider_test (id) VALUES (1)")

                transactions.transaction {
                    Transactions.currentTransaction() shouldBe ytreHandle
                    Transactions.currentTransaction().execute("INSERT INTO transaction_provider_test (id) VALUES (2)")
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
                transactions.transaction {
                    Transactions.currentTransaction().execute("INSERT INTO transaction_provider_test (id) VALUES (1)")
                    transactions.transaction {
                        Transactions.currentTransaction().execute("INSERT INTO transaction_provider_test (id) VALUES (2)")
                    }
                    throw feil
                }
            }.message shouldBe feil.message

            rowCount(dataSource) shouldBe 0
            transactions.transaction {
                Transactions.currentTransaction().execute("INSERT INTO transaction_provider_test (id) VALUES (3)")
            }
            rowCount(dataSource) shouldBe 1
        }

        test("transaksjonscallback kan returnere en typet verdi") {
            val result =
                transactions.transaction {
                    val handle = Transactions.currentTransaction()
                    handle.execute("INSERT INTO transaction_provider_test (id) VALUES (1)")
                    handle.createQuery("SELECT COUNT(*) FROM transaction_provider_test")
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
