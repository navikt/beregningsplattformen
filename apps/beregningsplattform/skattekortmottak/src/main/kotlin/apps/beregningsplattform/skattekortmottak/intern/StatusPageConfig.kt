package apps.beregningsplattform.skattekortmottak.intern

import java.time.DateTimeException
import java.util.concurrent.CancellationException

import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.serialization.Serializable

import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.createRouteScopedPlugin
import io.ktor.server.application.hooks.CallFailed
import io.ktor.server.plugins.BadRequestException
import io.ktor.server.request.path
import io.ktor.server.response.respondText
import libs.kotlinx.KotlinxJson
import libs.log.open
import libs.log.sensitive

internal val SkattekortErrorHandler =
    createRouteScopedPlugin("SkattekortErrorHandler") {
        on(CallFailed) { call, cause ->
            when (cause) {
                is CancellationException -> throw cause
                is SkattekortUtilgjengeligException -> {
                    open.warn("Kunne ikke kontakte skattekorttjenesten")
                    call.respondApiError(
                        status = HttpStatusCode.ServiceUnavailable,
                        message = "Kunne ikke kontakte skattekorttjenesten. Prøv igjen senere.",
                    )
                }
                is BadRequestException, is IllegalArgumentException, is DateTimeException -> {
                    open.warn("Avviste skattekort med ugyldig format eller innhold")
                    call.respondApiError(
                        status = HttpStatusCode.BadRequest,
                        message = "Avviste skattekort med ugyldig format eller innhold",
                    )
                }
                else -> {
                    open.error("En teknisk feil har oppstått")
                    sensitive.error("En teknisk feil har oppstått", cause)
                    call.respondApiError(
                        status = HttpStatusCode.InternalServerError,
                        message = "En teknisk feil har oppstått. Ta kontakt med utviklerne",
                    )
                }
            }
        }
    }

@Serializable
internal data class ApiError(
    val timestamp: Instant,
    val status: Int,
    val error: String,
    val message: String?,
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
