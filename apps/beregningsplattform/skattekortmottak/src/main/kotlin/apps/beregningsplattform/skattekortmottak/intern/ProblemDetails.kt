package apps.beregningsplattform.skattekortmottak.intern

import java.time.DateTimeException
import java.util.concurrent.CancellationException

import kotlinx.serialization.Serializable

import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.createRouteScopedPlugin
import io.ktor.server.application.hooks.CallFailed
import io.ktor.server.plugins.BadRequestException
import io.ktor.server.response.respondText
import libs.kotlinx.KotlinxJson
import libs.log.open
import libs.log.sensitive

internal val SkattekortProblemDetails =
    createRouteScopedPlugin("SkattekortProblemDetails") {
        on(CallFailed) { call, cause ->
            when (cause) {
                is CancellationException -> throw cause
                is SkattekortUtilgjengeligException -> {
                    open.error("Kunne ikke kontakte skattekorttjenesten")
                    sensitive.error("Kunne ikke kontakte skattekorttjenesten", cause)
                    call.respondProblem(
                        status = HttpStatusCode.ServiceUnavailable,
                        title = "Tjenesten er utilgjengelig",
                        detail = "Kunne ikke kontakte skattekorttjenesten. Prøv igjen senere.",
                    )
                }
                is BadRequestException, is IllegalArgumentException, is DateTimeException -> {
                    open.error("Avviste skattekort med ugyldig format eller innhold")
                    sensitive.error("Avviste skattekort med ugyldig format eller innhold", cause)
                    call.respondProblem(
                        status = HttpStatusCode.BadRequest,
                        title = "Ugyldig forespørsel",
                        detail = "Avviste skattekort med ugyldig format eller innhold",
                    )
                }
                else -> {
                    open.error("En teknisk feil har oppstått")
                    sensitive.error("En teknisk feil har oppstått", cause)
                    call.respondProblem(
                        status = HttpStatusCode.InternalServerError,
                        title = "Intern serverfeil",
                        detail = "En teknisk feil har oppstått. Ta kontakt med utviklerne",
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
