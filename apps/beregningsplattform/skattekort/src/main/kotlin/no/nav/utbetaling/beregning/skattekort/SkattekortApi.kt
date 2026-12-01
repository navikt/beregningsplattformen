package no.nav.utbetaling.beregning.skattekort

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.JsonDecodingException

import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.request.receive
import io.ktor.server.request.receiveText
import io.ktor.server.response.respond
import io.ktor.server.response.respondText
import io.ktor.server.routing.Route
import io.ktor.server.routing.post
import io.ktor.server.routing.route

import no.nav.utbetaling.beregning.kotlinx.KotlinxJson
import no.nav.utbetaling.beregning.log.appLog
import no.nav.utbetaling.beregning.log.secureLog
import no.nav.utbetaling.beregning.skattekort.intern.SkattekortBestillingRequest
import no.nav.utbetaling.beregning.skattekort.intern.SkattekortBestillingResponse

const val SKATTEKORT_API_PATH = "/api/v1/skattekort"

@OptIn(ExperimentalSerializationApi::class)
fun Route.skattekortApi(skattekort: Skattekort) {
    val skattekortService = skattekort.service
    route(SKATTEKORT_API_PATH) {
        post("bestill-skattekort") {
            val skattekortBestillingRequest = call.receive<SkattekortBestillingRequest>()
            skattekortService.bestillSkattekort(skattekortBestillingRequest)
        }

        post("motta-skattekort-bestilling") {
            try {
                val skattekortBestillingResponse = KotlinxJson.decodeFromString<SkattekortBestillingResponse>(call.receiveText())
                skattekortService.processSkattekortBestilling(skattekortBestillingResponse)
                call.respond(HttpStatusCode.Accepted)
            } catch (e: JsonDecodingException) {
                appLog.warn("Avviste skattekort med ugyldig format eller innhold")
                secureLog.error("Avviste skattekort med ugyldig format eller innhold", e)
                call.respondText(
                    text = "Avviste skattekort med ugyldig format eller innhold",
                    contentType = ContentType.parse("application/problem+json"),
                    status = HttpStatusCode.BadRequest,
                )
            }
        }
    }
}
