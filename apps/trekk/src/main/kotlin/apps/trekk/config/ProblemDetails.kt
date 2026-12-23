package apps.trekk.config

import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException

import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.plugins.BadRequestException
import io.ktor.server.plugins.CannotTransformContentToTypeException
import io.ktor.server.plugins.UnsupportedMediaTypeException
import io.ktor.server.plugins.requestvalidation.RequestValidationException
import io.ktor.server.plugins.statuspages.StatusPagesConfig
import io.ktor.server.response.respondText
import libs.authorization.AuthorizationException
import libs.kotlinx.KotlinxJson
import libs.log.open
import libs.log.sensitive

internal fun StatusPagesConfig.problemDetails() {
    exception<Exception> { call, cause ->
        when (cause) {
            is CancellationException -> throw cause
            is AuthorizationException -> {
                open.error("Avviste trekkoppslag uten tilgang")
                sensitive.error("Avviste trekkoppslag uten tilgang", cause)
                call.respondProblem(
                    status = HttpStatusCode.Forbidden,
                    title = "Ingen tilgang",
                    detail = "Du har ikke tilgang til å utføre denne handlingen",
                )
            }
            is BadRequestException, is RequestValidationException, is SerializationException -> {
                open.error("Avviste ugyldig trekkforespørsel")
                sensitive.error("Avviste ugyldig trekkforespørsel ({})", cause.javaClass.simpleName)
                call.respondProblem(
                    status = HttpStatusCode.BadRequest,
                    title = "Ugyldig forespørsel",
                    detail = "Forespørselen har ugyldig format eller innhold",
                )
            }
            is UnsupportedMediaTypeException, is CannotTransformContentToTypeException -> {
                open.error("Avviste trekkforespørsel med ugyldig medietype")
                sensitive.error("Avviste trekkforespørsel med ugyldig medietype ({})", cause.javaClass.simpleName)
                call.respondProblem(
                    status = HttpStatusCode.UnsupportedMediaType,
                    title = "Medietypen støttes ikke",
                    detail = "Forespørselen må sendes som JSON",
                )
            }
            else -> {
                open.error("Uventet feil ved behandling av trekkforespørsel")
                sensitive.error("Uventet feil ved behandling av trekkforespørsel", cause)
                call.respondProblem(
                    status = HttpStatusCode.InternalServerError,
                    title = "Intern serverfeil",
                    detail = "En teknisk feil har oppstått",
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

private suspend fun ApplicationCall.respondProblem(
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
