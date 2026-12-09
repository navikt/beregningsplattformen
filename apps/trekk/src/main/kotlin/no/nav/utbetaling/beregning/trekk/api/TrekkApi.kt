package no.nav.utbetaling.beregning.trekk.api

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.auth.jwt.JWTPrincipal
import io.ktor.server.auth.principal
import io.ktor.server.request.receiveText
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.post
import libs.kotlinx.KotlinxJson

import no.nav.utbetaling.beregning.trekk.TrekkService

class TrekkApi(
    private val trekkService: TrekkService,
) {
    fun Route.trekkroutes() {
        post("/api/trekkvedtak/v1") {
            call.response.headers.append(HttpHeaders.CacheControl, "no-store")

            val principal = call.principal<JWTPrincipal>()
            if (principal == null) {
                call.respond(HttpStatusCode.Unauthorized)
                return@post
            }
            if (!principal.harRolleForTrekkoppslag()) {
                call.respond(HttpStatusCode.Forbidden)
                return@post
            }

            val request = call.mottaValidertFodselsnummer()
            if (request == null) {
                call.respond(HttpStatusCode.BadRequest)
                return@post
            }

            val trekk = withContext(Dispatchers.IO) { trekkService.hentTrekkForBruker(request.fodselsnummer) }
            call.respond(trekk)
        }
    }
}

private fun JWTPrincipal.harRolleForTrekkoppslag(): Boolean {
    if (payload.getClaim("idtyp").asString() != "app") return false

    return try {
        payload.getClaim("roles").asArray(String::class.java)?.contains("trekk:read") == true
    } catch (_: Exception) {
        false
    }
}

// TODO bør skrive om serialiseringen
private suspend fun io.ktor.server.application.ApplicationCall.mottaValidertFodselsnummer(): TrekkOppslagRequest? {
    val body =
        try {
            receiveText()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return null
        }

    val requestJson =
        try {
            KotlinxJson.parseToJsonElement(body) as? JsonObject ?: return null
        } catch (_: SerializationException) {
            return null
        }

    val fodselsnummer = requestJson["fodselsnummer"] as? JsonPrimitive ?: return null
    if (!fodselsnummer.isString) return null

    return fodselsnummer.content
        .takeIf { it.length == 11 && it.all { tegn -> tegn in '0'..'9' } }
        ?.let(::TrekkOppslagRequest)
}
