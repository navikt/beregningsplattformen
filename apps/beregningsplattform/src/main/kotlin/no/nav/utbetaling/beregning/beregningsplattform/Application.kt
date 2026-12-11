package no.nav.utbetaling.beregning.beregningsplattform

import io.ktor.server.application.Application
import io.ktor.server.engine.applicationEnvironment
import io.ktor.server.engine.connector
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import libs.log.openLogger

import no.nav.utbetaling.beregning.beregningsplattform.config.ApplicationState
import no.nav.utbetaling.beregning.beregningsplattform.config.Profile
import no.nav.utbetaling.beregning.beregningsplattform.config.PropertiesConfig
import no.nav.utbetaling.beregning.beregningsplattform.config.applicationLifecycleConfig
import no.nav.utbetaling.beregning.beregningsplattform.config.installMetrics
import no.nav.utbetaling.beregning.beregningsplattform.config.loadEnv

fun main() {
    embeddedServer(
        factory = Netty,
        environment = applicationEnvironment { log = openLogger("apps.beregningsplattform.application") },
        configure = { connector { port = 8080 } },
        module = Application::beregningsplattform,
    ).start(true)
}

private fun Application.beregningsplattform() {
    PropertiesConfig.load(environment.config.loadEnv())
    val applicationState = ApplicationState()
    applicationLifecycleConfig(applicationState)
    installMetrics()

    when (PropertiesConfig.applicationProperties.profile) {
        Profile.PROD -> prodApplication(applicationState)
        Profile.LOCAL,
        Profile.TEST,
        Profile.DEV,
        -> devApplication(applicationState)
    }
}
