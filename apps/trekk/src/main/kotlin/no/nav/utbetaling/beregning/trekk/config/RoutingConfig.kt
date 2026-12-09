package no.nav.utbetaling.beregning.trekk.config

import io.ktor.server.application.Application
import io.ktor.server.auth.authenticate
import io.ktor.server.routing.routing

import no.nav.utbetaling.beregning.trekk.TrekkService
import no.nav.utbetaling.beregning.trekk.api.TrekkApi

fun Application.routingConfig(
    trekkService: TrekkService,
    applicationState: ApplicationState,
    readynessCheck: suspend () -> Boolean,
) {
    routing {
        authenticate(AUTHENTICATION_NAME) {
            with(TrekkApi(trekkService)) { trekkroutes() }
        }
        internalNaisRoutes(
            applicationState,
            readynessCheck = readynessCheck,
        )
    }
}
