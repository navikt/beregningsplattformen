package no.nav.utbetaling.beregning.skattekort

import java.time.DateTimeException

import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.request.receiveText
import io.ktor.server.response.respond
import io.ktor.server.response.respondText
import io.ktor.server.routing.Route
import io.ktor.server.routing.post
import io.ktor.server.routing.route
import libs.kotlinx.KotlinxJson
import libs.log.appLog
import libs.log.secureLog

import no.nav.utbetaling.beregning.skattekort.intern.SkattekortBestillingRequest
import no.nav.utbetaling.beregning.skattekort.intern.SkattekortBestillingResponse
import no.nav.utbetaling.beregning.skattekort.intern.SkattekortService
import no.nav.utbetaling.beregning.skattekort.intern.SkattekortUtilgjengeligException

const val SKATTEKORT_API_PATH = "/api/v1/skattekort"

fun Route.skattekortApi(skattekort: Skattekort) = skattekortApi(skattekort.service)

internal fun Route.skattekortApi(skattekortService: SkattekortService) {
    route(SKATTEKORT_API_PATH) {
        post("bestill-skattekort") {
            call.behandleRequest {
                val skattekortBestillingRequest = KotlinxJson.decodeFromString<SkattekortBestillingRequest>(call.receiveText())
                skattekortService.bestillSkattekort(skattekortBestillingRequest)
            }
        }

        post("motta-skattekort-bestilling") {
            call.behandleRequest {
                val skattekortBestillingResponse = KotlinxJson.decodeFromString<SkattekortBestillingResponse>(call.receiveText())
                skattekortService.processSkattekortBestilling(skattekortBestillingResponse)
            }
        }
    }
}

private suspend fun ApplicationCall.behandleRequest(behandle: suspend () -> Unit) {
    try {
        behandle()
        respond(HttpStatusCode.Accepted)
    } catch (e: SkattekortUtilgjengeligException) {
        appLog.warn("Kunne ikke kontakte skattekorttjenesten")
        secureLog.error("Kunne ikke kontakte skattekorttjenesten", e)
        respondText(
            text = """{"type":"about:blank","title":"Skattekorttjenesten er utilgjengelig","status":503,"detail":"Kunne ikke kontakte skattekorttjenesten. Prøv igjen senere."}""",
            contentType = ContentType.parse("application/problem+json"),
            status = HttpStatusCode.ServiceUnavailable,
        )
    } catch (e: IllegalArgumentException) {
        avvisRequest(e)
    } catch (e: DateTimeException) {
        avvisRequest(e)
    }
}

private suspend fun ApplicationCall.avvisRequest(feil: Exception) {
    appLog.warn("Avviste skattekort med ugyldig format eller innhold")
    secureLog.error("Avviste skattekort med ugyldig format eller innhold", feil)
    respondText(
        text = """{"type":"about:blank","title":"Avviste skattekort med ugyldig format eller innhold","status":400}""",
        contentType = ContentType.parse("application/problem+json"),
        status = HttpStatusCode.BadRequest,
    )
}
