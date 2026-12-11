package no.nav.utbetaling.beregning.trekk.config

import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException

import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.install
import io.ktor.server.plugins.BadRequestException
import io.ktor.server.plugins.CannotTransformContentToTypeException
import io.ktor.server.plugins.UnsupportedMediaTypeException
import io.ktor.server.plugins.requestvalidation.RequestValidationException
import io.ktor.server.plugins.statuspages.StatusPages
import io.ktor.server.request.path
import io.ktor.server.response.respondText
import libs.authorization.AuthorizationException
import libs.kotlinx.KotlinxJson
import libs.log.open
import libs.log.sensitive

fun Application.statusPageConfig() {
    install(StatusPages) {
        exception<Exception> { call, cause ->
            when (cause) {
                is CancellationException -> throw cause
                is AuthorizationException ->
                    call.respondApiError(
                        HttpStatusCode.Forbidden,
                        "Du har ikke tilgang til å utføre denne handlingen",
                    )
                is BadRequestException, is RequestValidationException, is SerializationException ->
                    call.respondApiError(
                        HttpStatusCode.BadRequest,
                        "Forespørselen har ugyldig format eller innhold",
                    )
                is UnsupportedMediaTypeException, is CannotTransformContentToTypeException ->
                    call.respondApiError(
                        HttpStatusCode.UnsupportedMediaType,
                        "Forespørselen må sendes som JSON",
                    )
                else -> {
                    open.error("En teknisk feil har oppstått. Sjekk Team Logs")
                    sensitive.error("En teknisk feil har oppstått", cause)
                    call.respondApiError(
                        HttpStatusCode.InternalServerError,
                        "En teknisk feil har oppstått",
                    )
                }
            }
        }
    }
}

@Serializable
private data class ApiError(
    val timestamp: Instant,
    val status: Int,
    val error: String,
    val message: String,
    val path: String,
)

private suspend fun ApplicationCall.respondApiError(
    status: HttpStatusCode,
    message: String,
) {
    val apiError =
        ApiError(
            timestamp = Clock.System.now(),
            status = status.value,
            error = status.description,
            message = message,
            path = request.path(),
        )
    respondText(
        text = KotlinxJson.encodeToString(apiError),
        contentType = ContentType.Application.Json,
        status = status,
    )
}
