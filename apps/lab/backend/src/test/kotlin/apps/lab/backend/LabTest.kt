package apps.lab.backend

import apps.lab.backend.api.beregningApi
import apps.lab.backend.config.installCallLogging
import apps.lab.backend.config.installContentNegotiation
import apps.lab.backend.config.installProblemDetails
import io.ktor.server.application.Application
import io.ktor.server.engine.applicationEnvironment
import io.ktor.server.engine.connector
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import io.ktor.server.routing.routing
import libs.log.openLogger

fun main() {
    embeddedServer(
        factory = Netty,
        environment = applicationEnvironment { log = openLogger("apps.lab.backend.testapplication") },
        configure = { connector { port = 8080 } },
        module = Application::testModule,
    ).start(true)
}

private fun Application.testModule() {
    installCallLogging()
    installContentNegotiation()
    installProblemDetails()
    routing {
        beregningApi()
    }
}
