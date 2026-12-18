package apps.trekk.api

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

import apps.trekk.TrekkService
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.post
import io.ktor.server.routing.route
import libs.authorization.hasAppRole
import libs.authorization.requireAccess

const val API_V1 = "/api/v1"
const val TREKK_VEDTAK = "trekkvedtak"

fun Route.trekkApi(trekkService: TrekkService) {
    route(API_V1) {
        post(TREKK_VEDTAK) {
            call.requireAccess {
                hasAppRole("trekk-read")
            }
            val request = call.receive<TrekkOppslagRequest>()
            val trekk =
                withContext(Dispatchers.IO) {
                    trekkService.hentTrekkForBruker(request.fodselsnummer, request.fom)
                }
            call.respond(trekk)
        }
    }
}
