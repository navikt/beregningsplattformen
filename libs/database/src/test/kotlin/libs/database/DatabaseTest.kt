package libs.database

import java.sql.DriverManager

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import org.testcontainers.containers.PostgreSQLContainer

class DatabaseTest :
    FunSpec({
        val postgres = PostgreSQLContainer<Nothing>("postgres:17-alpine")

        beforeSpec {
            postgres.start()
        }
        afterSpec {
            postgres.stop()
        }

        test("initialisering bruker tilkoblingsinnstillingene fra DatabaseConfig") {
            val config = postgres.newDatabaseConfig()

            DriverManager.getConnection(config.jdbcUrl, config.username, config.password).use { connection ->
                connection.createStatement().use { statement ->
                    statement.execute("CREATE TABLE configuration_marker (id INT PRIMARY KEY)")
                    statement.executeUpdate("INSERT INTO configuration_marker VALUES (1)")
                }

                Database.initialize(config).use { dataSource ->
                    dataSource.connection.use { pooledConnection ->
                        pooledConnection.metaData.databaseProductName shouldBe "PostgreSQL"
                        pooledConnection.createStatement().use { statement ->
                            statement.executeQuery("SELECT id FROM configuration_marker").use { result ->
                                result.next() shouldBe true
                                result.getInt(1) shouldBe 1
                            }
                        }
                    }
                }
            }
        }

        test("frisk pool er sunn og returnerer forbindelsen etter lån") {
            Database
                .initialize(
                    config = postgres.newDatabaseConfig(),
                ) {
                    maximumPoolSize = 1
                    minimumIdle = 1
                }.use { dataSource ->
                    dataSource.isHealthy() shouldBe true

                    dataSource.connection.use {
                        dataSource.hikariPoolMXBean.activeConnections shouldBe 1
                    }

                    dataSource.hikariPoolMXBean.activeConnections shouldBe 0
                }
        }

        test("lukket pool er ikke sunn") {
            Database
                .initialize(
                    config = postgres.newDatabaseConfig(),
                ).use { dataSource ->
                    dataSource.close()

                    dataSource.isHealthy() shouldBe false
                }
        }
    })
