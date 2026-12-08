package no.nav.utbetaling.beregning.trekk.config

import java.util.UUID

import kotlinx.coroutines.CancellationException
import kotlinx.serialization.SerializationException

import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.Application
import io.ktor.server.application.install
import io.ktor.server.plugins.BadRequestException
import io.ktor.server.plugins.UnsupportedMediaTypeException
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.plugins.statuspages.StatusPages
import io.ktor.server.response.respond
import libs.kotlinx.KotlinxJson
import libs.log.Log

fun Application.trekkApiConfig() {
    install(ContentNegotiation) {
        json(KotlinxJson)
    }
    install(StatusPages) {
        exception<Exception> { call, cause ->
            when (cause) {
                is CancellationException -> throw cause
                is BadRequestException, is SerializationException -> call.respond(HttpStatusCode.BadRequest)
                is UnsupportedMediaTypeException -> call.respond(HttpStatusCode.UnsupportedMediaType)
                else -> {
                    // Unntaksmeldinger og SQL-parametere kan inneholde personopplysninger.
                    val feilId = UUID.randomUUID().toString()
                    Log.error("Trekkoppslag feilet: feilId=$feilId, feiltype=${cause.javaClass.simpleName}")
                    call.respond(HttpStatusCode.InternalServerError)
                }
            }
        }
    }
}
