package no.nav.utbetaling.beregning.beregningsplattform.config

import io.ktor.server.application.Application
import io.ktor.server.auth.authenticate
import io.ktor.server.routing.routing
import libs.authentication.AuthenticationProviderNames

import no.nav.utbetaling.beregning.skattekort.Skattekort
import no.nav.utbetaling.beregning.skattekort.skattekortApi

internal fun Application.routingConfig(skattekort: Skattekort) {
    routing {
        authenticate(AuthenticationProviderNames.AZURE) {
            skattekortApi(skattekort)
        }
    }
}
