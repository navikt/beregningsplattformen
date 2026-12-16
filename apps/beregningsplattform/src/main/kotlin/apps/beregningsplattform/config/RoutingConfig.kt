package apps.beregningsplattform.config

import apps.beregningsplattform.skattekort.SkattekortMottak
import apps.beregningsplattform.skattekort.skattekortApi
import io.ktor.server.application.Application
import io.ktor.server.auth.authenticate
import io.ktor.server.routing.routing
import libs.authentication.AuthenticationProviderNames

internal fun Application.routingConfig(skattekort: SkattekortMottak) {
    routing {
        authenticate(AuthenticationProviderNames.AZURE) {
            skattekortApi(skattekort)
        }
    }
}
