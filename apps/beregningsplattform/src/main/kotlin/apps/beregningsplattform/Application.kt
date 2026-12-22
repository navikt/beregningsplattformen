package apps.beregningsplattform

import apps.beregningsplattform.config.ApplicationState
import apps.beregningsplattform.config.Profile
import apps.beregningsplattform.config.PropertiesConfig
import apps.beregningsplattform.config.applicationLifecycleConfig
import apps.beregningsplattform.config.installMetrics
import apps.beregningsplattform.config.loadEnv
import io.ktor.server.application.Application
import io.ktor.server.engine.applicationEnvironment
import io.ktor.server.engine.connector
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import libs.log.openLogger

fun main() {
    embeddedServer(
        factory = Netty,
        environment = applicationEnvironment { log = openLogger("apps.beregningsplattform.application") },
        configure = { connector { port = 8080 } },
        module = Application::beregningsplattform,
    ).start(wait = true)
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
