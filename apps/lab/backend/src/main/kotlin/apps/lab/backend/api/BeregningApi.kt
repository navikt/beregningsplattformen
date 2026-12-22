package apps.lab.backend.api

import apps.lab.backend.beregning.BeregningService
import apps.lab.backend.beregning.Beregningsresultat
import apps.lab.backend.beregning.Oppdragsfeil
import apps.lab.backend.beregning.Oppdragstidslinjeresultat
import apps.lab.backend.config.respondProblem
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.post
import io.ktor.server.routing.route

internal const val API_V1 = "/api/v1"

internal fun Route.beregningApi(beregningService: BeregningService = BeregningService()) {
    route(API_V1) {
        post("beregn") {
            val request = call.receive<BeregningRequest>()
            when (val resultat = beregningService.beregn(request)) {
                is Beregningsresultat.Beregnet ->
                    call.respond(BeregningResponse(resultat.oppdragstidslinje, resultat.beregningstidslinje))
                is Beregningsresultat.UgyldigOppdrag -> call.respondUgyldigOppdrag(resultat.feil)
            }
        }
    }
}

private suspend fun ApplicationCall.respondUgyldigOppdrag(feil: Oppdragstidslinjeresultat.Ugyldig) {
    val innsending = feil.innsending
    when (feil.type) {
        Oppdragsfeil.UGYLDIG_XML ->
            respondProblem(HttpStatusCode.BadRequest, "Innsending $innsending inneholder ugyldig oppdrags-XML.")
        Oppdragsfeil.BLANDET_UTBETALING_OG_SIMULERING ->
            respondProblem(HttpStatusCode.Conflict, "Innsending $innsending blander utbetaling og simulering.")
    }
}
