package no.nav.utbetaling.beregning.beregningsplattform.config

import javax.sql.DataSource

import io.ktor.server.application.Application
import io.ktor.server.auth.authenticate
import io.ktor.server.routing.routing
import libs.auth.TokenProvider

import no.nav.utbetaling.beregning.skattekort.Skattekort
import no.nav.utbetaling.beregning.skattekort.skattekortApi

fun Application.routingConfig(
    applicationState: ApplicationState,
    dataSource: DataSource,
    skattekort: Skattekort,
) {
    routing {
        internalNaisRoutes(applicationState, dataSource)
        authenticate(TokenProvider.AZURE) {
            skattekortApi(skattekort)
        }
    }
}
