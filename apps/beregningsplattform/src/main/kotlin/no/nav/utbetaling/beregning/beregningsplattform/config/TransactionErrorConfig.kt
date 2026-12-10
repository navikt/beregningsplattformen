package no.nav.utbetaling.beregning.beregningsplattform.config

import kotlin.time.Clock
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.application.createApplicationPlugin
import io.ktor.server.application.hooks.CallFailed
import io.ktor.server.application.install
import io.ktor.server.request.path
import io.ktor.server.response.respondText
import libs.jdbc.TransactionUnavailableException

internal fun Application.installTransactionErrorHandler() {
    install(TransactionErrorHandler)
}

private val TransactionErrorHandler =
    createApplicationPlugin("TransactionErrorHandler") {
        on(CallFailed) { call, cause ->
            if (cause !is TransactionUnavailableException) throw cause

            val status = HttpStatusCode.ServiceUnavailable
            val error =
                buildJsonObject {
                    put("timestamp", Clock.System.now().toString())
                    put("status", status.value)
                    put("error", status.description)
                    put("message", "Transaksjons-håndteringsfeil funnet. Meld feil til systemeier.")
                    put("path", call.request.path())
                }
            call.respondText(
                text = error.toString(),
                contentType = ContentType.Application.Json,
                status = status,
            )
        }
    }
