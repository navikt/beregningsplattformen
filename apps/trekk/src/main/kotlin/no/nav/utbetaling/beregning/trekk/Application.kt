package no.nav.utbetaling.beregning.trekk

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

import com.ibm.mq.jakarta.jms.MQQueue
import com.zaxxer.hikari.HikariDataSource
import com.zaxxer.hikari.metrics.micrometer.MicrometerMetricsTrackerFactory
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationStarted
import io.ktor.server.application.ApplicationStopped
import io.ktor.server.application.ApplicationStopping
import io.ktor.server.application.log
import io.ktor.server.engine.applicationEnvironment
import io.ktor.server.engine.connector
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import libs.jdbc.Jdbc
import libs.jdbc.isHealthy
import libs.jdbc.migrate
import libs.log.openLogger
import libs.mq.DefaultMQ
import libs.mq.MQConfig

import no.nav.utbetaling.beregning.trekk.Metrics.prometheusMeterRegistry
import no.nav.utbetaling.beregning.trekk.config.ApplicationState
import no.nav.utbetaling.beregning.trekk.config.PropertiesConfig
import no.nav.utbetaling.beregning.trekk.config.applicationLifecycleConfig
import no.nav.utbetaling.beregning.trekk.config.commonConfig
import no.nav.utbetaling.beregning.trekk.config.loadEnv
import no.nav.utbetaling.beregning.trekk.config.routingConfig
import no.nav.utbetaling.beregning.trekk.mq.TrekkConsumer

fun main() {
    embeddedServer(
        factory = Netty,
        environment = applicationEnvironment { log = openLogger("apps.trekk.application") },
        configure = { connector { port = 8080 } },
        module = Application::trekk,
    ).start(true)
}

private fun Application.trekk() {
    PropertiesConfig.load(environment.config.loadEnv())
    val applicationState = ApplicationState()
    val dataSource = initializeDatabase(PropertiesConfig.postgresProperties)
    val trekkService = TrekkService(dataSource)

    applicationLifecycleConfig(applicationState)
    commonConfig(PropertiesConfig.azureAdProperties.toTokenValidationConfig())
    routingConfig(
        trekkService,
        applicationState,
        readynessCheck = { applicationState.ready && withContext(Dispatchers.IO) { dataSource.isHealthy() } },
    )

    log.info("=== Kjører database migrasjoner ===")
    dataSource.migrate()
    log.info("=== Database migrasjoner fullført ===")

    val mqConfig =
        DefaultMQ(
            MQConfig(
                host = PropertiesConfig.mqProperties.hostname,
                port = PropertiesConfig.mqProperties.port,
                channel = PropertiesConfig.mqProperties.channel,
                manager = PropertiesConfig.mqProperties.manager,
                username = PropertiesConfig.mqProperties.username,
                password = PropertiesConfig.mqProperties.password,
            ),
            logger = log,
        )

    val trekkConsumer =
        TrekkConsumer(
            trekkService = trekkService,
            mq = mqConfig,
            listenerQueue = MQQueue(PropertiesConfig.mqProperties.trekkQueue),
            errorQueue = MQQueue(PropertiesConfig.mqProperties.trekkfeilQueue),
        )

    monitor.subscribe(ApplicationStarted) {
        log.info("Bruker profil: ${PropertiesConfig.applicationProperties.profile}")
        trekkConsumer.start()
        log.info("Trekk startet og lytter på kø: ${PropertiesConfig.mqProperties.trekkQueue}")
    }
    monitor.subscribe(ApplicationStopping) {
        log.info("Trekk applikasjonen stopper")
        trekkConsumer.close()
        log.info("MQ-konsument avsluttet lytting på kø: ${PropertiesConfig.mqProperties.trekkQueue}")
    }
}

internal fun Application.initializeDatabase(postgresProperties: PropertiesConfig.PostgresProperties): HikariDataSource {
    val dataSource =
        Jdbc.initialize(
            config = postgresProperties.toJdbcConfig(),
        ) {
            poolName = postgresProperties.name
            metricsTrackerFactory = MicrometerMetricsTrackerFactory(prometheusMeterRegistry)
        }
    monitor.subscribe(ApplicationStopped) {
        dataSource.close()
    }
    return dataSource
}
