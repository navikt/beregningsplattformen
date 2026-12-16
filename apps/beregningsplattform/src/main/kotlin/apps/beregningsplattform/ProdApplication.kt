package apps.beregningsplattform

import apps.beregningsplattform.config.ApplicationState
import apps.beregningsplattform.config.PropertiesConfig
import apps.beregningsplattform.config.installNaisRoutes
import apps.beregningsplattform.metrics.Metrics
import apps.beregningsplattform.oppdragsmottak.Oppdragsmottak
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationStarted
import io.ktor.server.application.ApplicationStopping
import io.ktor.server.application.log

internal fun Application.prodApplication(applicationState: ApplicationState) {
    installNaisRoutes(applicationState)

    // Modules
    val oppdragsmottak =
        Oppdragsmottak(
            config = PropertiesConfig.configFor("oppdragsmottak"),
            meterRegistry = Metrics.prometheusMeterRegistry,
            transaction = null,
            bestillSkattekort = null,
            migrate = null,
        )

    monitor.subscribe(ApplicationStarted) {
        log.info("Bruker profil: ${PropertiesConfig.applicationProperties.profile}")
        oppdragsmottak.start()
    }
    monitor.subscribe(ApplicationStopping) {
        log.info("Beregningsplattform applikasjonen stopper")
        oppdragsmottak.stop()
    }
}
