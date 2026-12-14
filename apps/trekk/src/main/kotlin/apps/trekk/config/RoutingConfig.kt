package apps.trekk.config

import apps.trekk.TrekkService
import apps.trekk.api.trekkApi
import io.ktor.server.application.Application
import io.ktor.server.auth.authenticate
import io.ktor.server.routing.routing
import libs.authentication.AuthenticationProviderNames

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
