package no.nav.utbetaling.beregning.beregningsplattform.database

import io.kotest.core.listeners.AfterSpecListener
import io.kotest.core.listeners.BeforeSpecListener
import io.kotest.core.spec.Spec
import org.testcontainers.containers.PostgreSQLContainer

import no.nav.utbetaling.beregning.beregningsplattform.config.PropertiesConfig

class PostgresListener :
    BeforeSpecListener,
    AfterSpecListener {
    private val config = PropertiesConfig.postgresProperties

    val container: PostgreSQLContainer<Nothing> =
        PostgreSQLContainer<Nothing>("postgres:18-alpine").apply {
            withReuse(false)
            withUsername(config.username)
            withPassword(config.password)
            withDatabaseName(config.name)
        }

    val properties: PropertiesConfig.PostgresProperties
        get() =
            config.copy(
                jdbcUrl = container.jdbcUrl,
                host = container.host,
                port = container.firstMappedPort,
            )

    override suspend fun beforeSpec(spec: Spec) {
        container.start()
    }

    override suspend fun afterSpec(spec: Spec) {
        container.stop()
    }
}
