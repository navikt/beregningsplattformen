package libs.database

import java.sql.DriverManager
import java.util.UUID

import org.testcontainers.containers.PostgreSQLContainer

internal fun PostgreSQLContainer<*>.newDatabaseConfig(): DatabaseConfig {
    val databaseName = "test_${UUID.randomUUID().toString().replace("-", "")}"
    DriverManager.getConnection(jdbcUrl, username, password).use { connection ->
        connection.createStatement().use { statement ->
            statement.execute("CREATE DATABASE $databaseName")
        }
    }
    return DatabaseConfig(
        jdbcUrl = "jdbc:postgresql://$host:${getMappedPort(PostgreSQLContainer.POSTGRESQL_PORT)}/$databaseName",
        username = username,
        password = password,
    )
}
