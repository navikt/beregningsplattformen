package no.nav.utbetaling.beregning.beregningsplattform.config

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
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.route
import io.ktor.server.routing.routing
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

import no.nav.utbetaling.beregning.beregningsplattform.metrics.Metrics

internal fun Application.installMetrics() {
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

internal fun Application.installContentNegotiation() {
    install(ContentNegotiation) {
        json(KotlinxJson)
    }
}

internal fun Application.installAzureAuthentication(tokenValidationConfig: TokenValidationConfig) {
    install(Authentication) {
        jwt(AuthenticationProviderNames.AZURE, tokenValidationConfig, openLogger("apps.beregningsplattform.api.authentication"))
    }
}

internal fun Application.installNaisRoutes(
    applicationState: ApplicationState,
    readynessCheck: suspend () -> Boolean = { true },
    alivenessCheck: suspend () -> Boolean = { true },
) {
    routing {
        route("internal") {
            get("isAlive") {
                if (applicationState.alive && alivenessCheck()) {
                    call.respondText("OK")
                } else {
                    call.respondText(
                        text = "Not alive",
                        status = HttpStatusCode.InternalServerError,
                    )
                }
            }
            get("isReady") {
                if (applicationState.ready && readynessCheck()) {
                    call.respondText("OK")
                } else {
                    call.respondText(
                        text = "Not ready",
                        status = HttpStatusCode.InternalServerError,
                    )
                }
            }
            get("metrics") {
                call.respondText(
                    Metrics.prometheusMeterRegistry.scrape(),
                )
            }
        }
    }
}

internal fun Application.applicationLifecycleConfig(applicationState: ApplicationState) {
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

internal class ApplicationState(
    var ready: Boolean = false,
    var alive: Boolean = false,
)
