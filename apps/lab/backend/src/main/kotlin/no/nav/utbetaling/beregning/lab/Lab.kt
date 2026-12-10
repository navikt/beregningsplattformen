package no.nav.utbetaling.beregning.lab

import io.ktor.server.application.Application
import io.ktor.server.application.log
import io.ktor.server.engine.applicationEnvironment
import io.ktor.server.engine.connector
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import libs.log.openLogger

import no.nav.utbetaling.beregning.lab.config.ApplicationState
import no.nav.utbetaling.beregning.lab.config.PropertiesConfig
import no.nav.utbetaling.beregning.lab.config.applicationLifecycleConfig
import no.nav.utbetaling.beregning.lab.config.commonConfig
import no.nav.utbetaling.beregning.lab.config.loadEnv
import no.nav.utbetaling.beregning.lab.config.routingConfig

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
    commonConfig(PropertiesConfig.azureAdProperties.toTokenValidationConfig())
    routingConfig(applicationState)
    log.info("Application started with profile: ${PropertiesConfig.applicationProperties.profile}")
}
