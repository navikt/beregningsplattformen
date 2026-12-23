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
import libs.log.open
import libs.log.sensitive

internal fun StatusPagesConfig.problemDetails() {
    exception<Throwable> { call, cause ->
        when (cause) {
            is CancellationException -> throw cause
            is UgyldigTrekkgrunnlagException -> {
                open.error("Avviste ugyldig trekkgrunnlag")
                sensitive.error("Ugyldig trekkgrunnlag", cause)
                call.respondProblem(
                    status = HttpStatusCode.BadRequest,
                    title = "Ugyldig forespørsel",
                    detail = cause.detalj,
                )
            }
            is BadRequestException, is RequestValidationException -> {
                open.error("Avviste ugyldig beregningsforespørsel")
                sensitive.error("Avviste ugyldig beregningsforespørsel", cause)
                call.respondProblem(
                    status = HttpStatusCode.BadRequest,
                    title = "Ugyldig forespørsel",
                    detail = "Kontroller formatet og innholdet i forespørselen.",
                )
            }
            else -> {
                open.error("Uventet feil ved behandling av beregningsforespørsel")
                sensitive.error("Uventet feil ved behandling av beregningsforespørsel", cause)
                call.respondProblem(
                    status = HttpStatusCode.InternalServerError,
                    title = "Intern serverfeil",
                    detail = "Det oppsto en teknisk feil. Prøv igjen senere.",
                )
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

suspend fun ApplicationCall.respondProblem(
    status: HttpStatusCode,
    title: String,
    detail: String,
) {
    respondText(
        text = KotlinxJson.encodeToString(ProblemDetails(title, status.value, detail)),
        contentType = ContentType("application", "problem+json"),
        status = status,
    )
}
