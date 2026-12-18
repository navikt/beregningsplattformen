package apps.beregningsplattform.skattekortmottak

import apps.beregningsplattform.skattekortmottak.intern.SkattekortBestillingRequest
import apps.beregningsplattform.skattekortmottak.intern.SkattekortBestillingResponse
import apps.beregningsplattform.skattekortmottak.intern.SkattekortErrorHandler
import apps.beregningsplattform.skattekortmottak.intern.SkattekortService
import io.ktor.http.HttpStatusCode
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.post
import io.ktor.server.routing.route

internal const val SKATTEKORT_API_PATH = "/api/v1/skattekort"

fun Route.skattekortApi(skattekortmottak: Skattekortmottak) = skattekortApi(skattekortmottak.service)

internal fun Route.skattekortApi(skattekortService: SkattekortService) {
    route(SKATTEKORT_API_PATH) {
        install(SkattekortErrorHandler)

        post("bestill-skattekort") {
            val skattekortBestillingRequest = call.receive<SkattekortBestillingRequest>()
            skattekortService.bestillSkattekort(skattekortBestillingRequest)
            call.respond(HttpStatusCode.Accepted)
        }

        post("motta-skattekort-bestilling") {
            val skattekortBestillingResponse = call.receive<SkattekortBestillingResponse>()
            skattekortService.behandleSkattekortBestilling(skattekortBestillingResponse)
            call.respond(HttpStatusCode.OK)
        }
    }
}
