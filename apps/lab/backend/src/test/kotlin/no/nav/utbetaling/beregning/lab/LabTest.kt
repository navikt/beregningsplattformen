package no.nav.utbetaling.beregning.lab

import io.ktor.server.application.Application
import io.ktor.server.engine.applicationEnvironment
import io.ktor.server.engine.connector
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import io.ktor.server.routing.routing
import libs.log.openLogger

import no.nav.utbetaling.beregning.lab.beregning.beregningApi
import no.nav.utbetaling.beregning.lab.config.commonConfig

fun main() {
    embeddedServer(
        factory = Netty,
        environment = applicationEnvironment { log = openLogger("apps.lab.backend.testapplication") },
        configure = { connector { port = 8080 } },
        module = Application::testModule,
    ).start(true)
}

private fun Application.testModule() {
    commonConfig()
    routing {
        beregningApi()
    }
}
