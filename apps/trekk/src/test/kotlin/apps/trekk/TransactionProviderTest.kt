package apps.trekk

import java.sql.SQLException

import apps.trekk.listener.PostgresListener
import com.zaxxer.hikari.HikariConfig
import com.zaxxer.hikari.HikariDataSource
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import libs.jdbc.migrate

internal class TransactionProviderTest :
    FunSpec({
        extensions(PostgresListener)

        test("oppgraderer trekkdatabasen fra V4 til V5 uten å legge eksisterende bevis i kø") {
            val dataSource = PostgresListener.dataSource
            val provider = TransactionProvider(dataSource)
            try {
                dataSource.migrate(schema = "trekk_v4_test") { target("4") }
                provider.transaction(readOnly = false) { handle ->
                    handle.execute("INSERT INTO trekk_v4_test.trekkvedtak_historikk (trekkvedtak) VALUES ('eksisterende bevis')")
                }

                dataSource.migrate(schema = "trekk_v4_test").migrationsExecuted shouldBe 1
                provider.transaction(readOnly = true) { handle ->
                    handle
                        .createQuery("SELECT trekkvedtak FROM trekk_v4_test.trekkvedtak_historikk")
                        .mapTo(String::class.java)
                        .one() shouldBe "eksisterende bevis"
                    handle.createQuery("SELECT COUNT(*) FROM trekk_v4_test.jobb").mapTo(Int::class.javaObjectType).one() shouldBe 0
                }
            } finally {
                provider.transaction(readOnly = false) { it.execute("DROP SCHEMA IF EXISTS trekk_v4_test CASCADE") }
            }
        }

        test("lesetransaksjonen avviser skriving og forbindelsen kan brukes til skriving etterpå") {
            try {
                PostgresListener.dataSource.connection.use { connection ->
                    connection.createStatement().use { statement ->
                        statement.execute("CREATE TABLE transaction_provider_test (id INTEGER PRIMARY KEY)")
                    }
                }

                HikariDataSource(
                    HikariConfig().apply {
                        jdbcUrl = PostgresListener.container.jdbcUrl
                        username = PostgresListener.container.username
                        password = PostgresListener.container.password
                        minimumIdle = 0
                        maximumPoolSize = 1
                    },
                ).use { dataSource ->
                    val provider = TransactionProvider(dataSource)

                    provider.transaction(readOnly = true) { handle ->
                        handle.isInTransaction() shouldBe true
                        handle.createQuery("SHOW transaction_read_only").mapTo(String::class.java).one() shouldBe "on"
                        handle.createQuery("SELECT 1").mapTo(Int::class.java).one() shouldBe 1
                    }

                    val exception =
                        shouldThrow<SQLException> {
                            provider.transaction(readOnly = true) { handle ->
                                handle.createUpdate("INSERT INTO transaction_provider_test (id) VALUES (1)").execute()
                            }
                        }
                    exception.sqlState shouldBe "25006"

                    provider.transaction(readOnly = false) { handle ->
                        handle.isInTransaction() shouldBe true
                        handle.createQuery("SHOW transaction_read_only").mapTo(String::class.java).one() shouldBe "off"
                        handle.createUpdate("INSERT INTO transaction_provider_test (id) VALUES (1)").execute() shouldBe 1
                    }

                    shouldThrow<IllegalStateException> {
                        provider.transaction(readOnly = false) { handle ->
                            handle.createUpdate("INSERT INTO transaction_provider_test (id) VALUES (2)").execute()
                            throw IllegalStateException("rollback test")
                        }
                    }

                    provider.transaction(readOnly = false) { handle ->
                        handle
                            .createQuery("SELECT COUNT(*) FROM transaction_provider_test")
                            .mapTo(Int::class.java)
                            .one() shouldBe 1
                    }
                }
            } finally {
                PostgresListener.dataSource.connection.use { connection ->
                    connection.createStatement().use { statement ->
                        statement.execute("DROP TABLE IF EXISTS transaction_provider_test")
                    }
                }
            }
        }
    })
