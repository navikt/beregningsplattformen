package no.nav.utbetaling.beregning.lab.config

import io.ktor.server.application.Application
import io.ktor.server.auth.authenticate
import io.ktor.server.routing.routing
import libs.authentication.AuthenticationProviderNames

import no.nav.utbetaling.beregning.lab.beregning.beregningApi

fun Application.routingConfig(applicationState: ApplicationState) {
    routing {
        internalNaisRoutes(applicationState)
        authenticate(AuthenticationProviderNames.AZURE) {
            beregningApi()
        }
    }
}
