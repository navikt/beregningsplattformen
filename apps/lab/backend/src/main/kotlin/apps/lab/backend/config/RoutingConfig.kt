package apps.lab.backend.config

import apps.lab.backend.api.beregningApi
import io.ktor.server.application.Application
import io.ktor.server.auth.authenticate
import io.ktor.server.routing.routing
import libs.authentication.AuthenticationProviderNames

internal fun Application.routingConfig(applicationState: ApplicationState) {
    routing {
        internalNaisRoutes(applicationState)
        authenticate(AuthenticationProviderNames.AZURE) {
            beregningApi()
        }
    }
}
