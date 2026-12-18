package apps.beregningsplattform.config

import apps.beregningsplattform.skattekortmottak.Skattekortmottak
import apps.beregningsplattform.skattekortmottak.skattekortApi
import io.ktor.server.application.Application
import io.ktor.server.auth.authenticate
import io.ktor.server.routing.routing
import libs.authentication.AuthenticationProviderNames

internal fun Application.routingConfig(skattekortmottak: Skattekortmottak) {
    routing {
        authenticate(AuthenticationProviderNames.AZURE) {
            skattekortApi(skattekortmottak)
        }
    }
}
