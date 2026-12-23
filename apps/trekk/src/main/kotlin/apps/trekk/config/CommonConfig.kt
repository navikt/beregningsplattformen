package apps.trekk.config

import apps.trekk.Metrics
import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationStarted
import io.ktor.server.application.ApplicationStopped
import io.ktor.server.application.ServerReady
import io.ktor.server.application.install
import io.ktor.server.application.log
import io.ktor.server.auth.Authentication
import io.ktor.server.metrics.micrometer.MicrometerMetrics
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.plugins.requestvalidation.RequestValidation
import io.ktor.server.plugins.statuspages.StatusPages
import io.ktor.server.response.respondText
import io.ktor.server.routing.Routing
import io.ktor.server.routing.get
import io.ktor.server.routing.route
import io.micrometer.core.instrument.binder.jvm.JvmGcMetrics
import io.micrometer.core.instrument.binder.jvm.JvmMemoryMetrics
import io.micrometer.core.instrument.binder.jvm.JvmThreadMetrics
import io.micrometer.core.instrument.binder.system.ProcessorMetrics
import io.micrometer.core.instrument.binder.system.UptimeMetrics
import libs.authentication.AuthenticationProviderNames
import libs.authentication.TokenValidationConfig
import libs.authentication.jwt
import libs.kotlinx.KotlinxJson
import libs.log.openLogger

fun Application.commonConfig(azureConfig: TokenValidationConfig) {
    install(Authentication) {
        jwt(AuthenticationProviderNames.AZURE, azureConfig, openLogger("apps.trekk.api.authentication"))
    }
    install(ContentNegotiation) {
        json(KotlinxJson)
    }
    install(RequestValidation) {
        requestValidationTrekkConfig()
    }
    install(StatusPages) {
        problemDetails()
    }
    install(MicrometerMetrics) {
        registry = Metrics.prometheusMeterRegistry
        meterBinders =
            listOf(
                UptimeMetrics(),
                JvmMemoryMetrics(),
                JvmGcMetrics(),
                JvmThreadMetrics(),
                ProcessorMetrics(),
            )
    }
}

fun Routing.internalNaisRoutes(
    applicationState: ApplicationState,
    readynessCheck: suspend () -> Boolean = { applicationState.ready },
    alivenessCheck: () -> Boolean = { applicationState.alive },
) {
    route("internal") {
        get("isAlive") {
            if (alivenessCheck()) {
                call.respondText("OK")
            } else {
                call.respondText(
                    text = "Not alive",
                    status = HttpStatusCode.InternalServerError,
                )
            }
        }
        get("isReady") {
            if (readynessCheck()) {
                call.respondText("OK")
            } else {
                call.respondText(
                    text = "Not ready",
                    status = HttpStatusCode.ServiceUnavailable,
                )
            }
        }
        get("metrics") {
            call.respondText(Metrics.prometheusMeterRegistry.scrape())
        }
    }
}

fun Application.applicationLifecycleConfig(applicationState: ApplicationState) {
    monitor.subscribe(ApplicationStarted) {
        applicationState.alive = true
        it.log.info("Application is started")
    }

    monitor.subscribe(ServerReady) {
        applicationState.ready = true
        it.log.info("Server is ready")
    }

    monitor.subscribe(ApplicationStopped) {
        applicationState.alive = false
        applicationState.ready = false
        it.log.info("Application is stopped")
    }
}

class ApplicationState(
    var ready: Boolean = false,
    var alive: Boolean = false,
)
