package no.nav.utbetaling.beregning.trekk.config

import io.ktor.server.application.Application
import io.ktor.server.auth.authenticate
import io.ktor.server.routing.routing
import libs.authentication.AuthenticationProviderNames

import no.nav.utbetaling.beregning.trekk.TrekkService
import no.nav.utbetaling.beregning.trekk.api.trekkApi

fun Application.routingConfig(
    trekkService: TrekkService,
    applicationState: ApplicationState,
    readynessCheck: suspend () -> Boolean,
) {
    routing {
        authenticate(AuthenticationProviderNames.AZURE) {
            trekkApi(trekkService)
        }
        internalNaisRoutes(
            applicationState,
            readynessCheck = readynessCheck,
        )
    }
}
