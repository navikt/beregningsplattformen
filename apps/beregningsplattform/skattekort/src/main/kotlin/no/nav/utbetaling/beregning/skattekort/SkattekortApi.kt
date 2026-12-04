package no.nav.utbetaling.beregning.skattekort

import io.ktor.http.HttpStatusCode
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.post
import io.ktor.server.routing.route

import no.nav.utbetaling.beregning.skattekort.intern.SkattekortBestillingRequest
import no.nav.utbetaling.beregning.skattekort.intern.SkattekortBestillingResponse
import no.nav.utbetaling.beregning.skattekort.intern.SkattekortErrorHandler
import no.nav.utbetaling.beregning.skattekort.intern.SkattekortService

internal const val SKATTEKORT_API_PATH = "/api/v1/skattekort"

fun Route.skattekortApi(skattekort: Skattekort) = skattekortApi(skattekort.service)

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
