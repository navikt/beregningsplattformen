package apps.lab.backend

import apps.lab.backend.config.ApplicationState
import apps.lab.backend.config.PropertiesConfig
import apps.lab.backend.config.applicationLifecycleConfig
import apps.lab.backend.config.installAzureAuthentication
import apps.lab.backend.config.installCallLogging
import apps.lab.backend.config.installContentNegotiation
import apps.lab.backend.config.installMetrics
import apps.lab.backend.config.installProblemDetails
import apps.lab.backend.config.loadEnv
import apps.lab.backend.config.routingConfig
import io.ktor.server.application.Application
import io.ktor.server.application.log
import io.ktor.server.engine.applicationEnvironment
import io.ktor.server.engine.connector
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import libs.log.openLogger

fun main() {
    embeddedServer(
        factory = Netty,
        environment = applicationEnvironment { log = openLogger("apps.lab.backend.application") },
        configure = { connector { port = 8080 } },
        module = Application::module,
    ).start(true)
}

private fun Application.module() {
    PropertiesConfig.load(environment.config.loadEnv())
    val applicationState = ApplicationState()

    applicationLifecycleConfig(applicationState)
    installAzureAuthentication(PropertiesConfig.azureAdProperties.toTokenValidationConfig())
    installCallLogging()
    installContentNegotiation()
    installProblemDetails()
    installMetrics()
    routingConfig(applicationState)
    log.info("Application started with profile: ${PropertiesConfig.applicationProperties.profile}")
}
