package apps.lab.backend.config

import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable

import apps.lab.backend.beregning.UgyldigTrekkgrunnlagException
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.plugins.BadRequestException
import io.ktor.server.plugins.requestvalidation.RequestValidationException
import io.ktor.server.plugins.statuspages.StatusPagesConfig
import io.ktor.server.response.respondText
import libs.kotlinx.KotlinxJson
import libs.log.sensitiveLogger

private val apiErrorLogger = sensitiveLogger("apps.lab.backend.api.error")

internal fun StatusPagesConfig.problemDetails() {
    exception<Throwable> { call, cause ->
        when (cause) {
            is CancellationException -> throw cause
            is UgyldigTrekkgrunnlagException -> {
                apiErrorLogger.warn("Avviste ugyldig trekkgrunnlag", cause)
                call.respondProblem(HttpStatusCode.BadRequest, cause.detalj)
            }
            is BadRequestException, is RequestValidationException -> {
                apiErrorLogger.warn("Avviste ugyldig beregningsforespørsel", cause)
                call.respondProblem(HttpStatusCode.BadRequest, "Kontroller formatet og innholdet i forespørselen.")
            }
            else -> {
                apiErrorLogger.error("Uventet feil ved behandling av beregningsforespørsel", cause)
                call.respondProblem(HttpStatusCode.InternalServerError, "Det oppsto en teknisk feil. Prøv igjen senere.")
            }
        }
    }
}

@Serializable
private data class ProblemDetails(
    val title: String,
    val status: Int,
    val detail: String,
)

internal suspend fun ApplicationCall.respondProblem(
    status: HttpStatusCode,
    detaljer: String,
) {
    val title =
        when (status) {
            HttpStatusCode.BadRequest -> "Ugyldig forespørsel"
            HttpStatusCode.Conflict -> "Konflikt"
            HttpStatusCode.InternalServerError -> "Intern serverfeil"
            else -> status.description
        }
    respondText(
        text = KotlinxJson.encodeToString(ProblemDetails(title, status.value, detaljer)),
        contentType = ContentType("application", "problem+json"),
        status = status,
    )
}
