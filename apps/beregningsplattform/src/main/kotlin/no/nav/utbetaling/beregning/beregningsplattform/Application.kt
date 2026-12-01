package no.nav.utbetaling.beregning.beregningsplattform

import com.zaxxer.hikari.HikariDataSource
import com.zaxxer.hikari.metrics.micrometer.MicrometerMetricsTrackerFactory
import io.ktor.client.plugins.logging.LogLevel
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationStarted
import io.ktor.server.application.ApplicationStopped
import io.ktor.server.application.ApplicationStopping
import io.ktor.server.auth.authenticate
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import io.ktor.server.routing.routing
import libs.auth.AzureTokenProvider
import libs.auth.TokenProvider

import no.nav.utbetaling.beregning.beregningsmottak.Beregningslytter
import no.nav.utbetaling.beregning.beregningsmottak.Beregningsmottak
import no.nav.utbetaling.beregning.beregningsmottak.Stormaskinberegning
import no.nav.utbetaling.beregning.beregningsplattform.config.ApplicationState
import no.nav.utbetaling.beregning.beregningsplattform.config.PropertiesConfig
import no.nav.utbetaling.beregning.beregningsplattform.config.applicationLifecycleConfig
import no.nav.utbetaling.beregning.beregningsplattform.config.commonConfig
import no.nav.utbetaling.beregning.beregningsplattform.config.internalNaisRoutes
import no.nav.utbetaling.beregning.beregningsplattform.config.loadEnv
import no.nav.utbetaling.beregning.beregningsplattform.metrics.Metrics
import no.nav.utbetaling.beregning.http.HttpClientFactory
import no.nav.utbetaling.beregning.jdbc.Jdbc
import no.nav.utbetaling.beregning.jdbc.migrate
import no.nav.utbetaling.beregning.kotlinx.KotlinxJson
import no.nav.utbetaling.beregning.log.Log
import no.nav.utbetaling.beregning.log.httpLog
import no.nav.utbetaling.beregning.oppdragsmottak.Oppdragsmottak
import no.nav.utbetaling.beregning.skattekort.SkattekortService
import no.nav.utbetaling.beregning.skattekort.skattekortApi

fun main() {
    embeddedServer(Netty, port = 8080, module = Application::beregningsplattform).start(true)
}

private fun Application.beregningsplattform() {
    PropertiesConfig.load(environment.config.loadEnv())
    val applicationState = ApplicationState()
    val azureConfig = PropertiesConfig.azureAdProperties.toAzureConfig()
    commonConfig(azureConfig)
    applicationLifecycleConfig(applicationState)

    val dataSource = initializeDatabase(PropertiesConfig.postgresProperties)
    Log.info("Starter alle databasemigreringer")
    Log.info("Kjører migreringer for skattekort")
    dataSource.migrate(schema = "skattekort") {
        locations("classpath:db/migration/skattekort")
    }
    Log.info("Migreringer for skattekort er fullført")

    Log.info("Alle databasemigreringer er fullført")

    val httpClient = HttpClientFactory.new(KotlinxJson, httpLog, logLevel = LogLevel.NONE)

    val azureTokenProvider =
        AzureTokenProvider(
            json = KotlinxJson,
            config = azureConfig,
        )

    val skattekortService =
        SkattekortService(
            dataSource = dataSource,
            config = PropertiesConfig.configFor("skattekort"),
            azureTokenProvider = azureTokenProvider,
            httpKlient = httpClient,
        )

    routing {
        internalNaisRoutes(applicationState, dataSource)
        authenticate(TokenProvider.AZURE) {
            skattekortApi(skattekortService)
        }
    }

    val oppdragsmottak =
        Oppdragsmottak(
            config = PropertiesConfig.configFor("oppdragsmottak"),
            meterRegistry = Metrics.prometheusMeterRegistry,
            dataSource = dataSource,
            brukDatabase = false,
        )

    val beregningsmottak =
        Beregningsmottak(
            config = PropertiesConfig.configFor("beregningsmottak"),
            beregningslyttere =
                listOf(
                    object : Beregningslytter {
                        override fun nyBeregning(beregning: Stormaskinberegning) {
                            Log.info("Mottatt ny beregning fra stormaskin")
                        }
                    },
                ),
        )

    monitor.subscribe(ApplicationStarted) {
        Log.info("Bruker profil: ${PropertiesConfig.applicationProperties.profile}")
        oppdragsmottak.start()
        beregningsmottak.start()
    }
    monitor.subscribe(ApplicationStopping) {
        Log.info("Beregningsplattform applikasjonen stopper")
        oppdragsmottak.stop()
        beregningsmottak.stop()
        httpClient.close()
    }
}

internal fun Application.initializeDatabase(postgresProperties: PropertiesConfig.PostgresProperties): HikariDataSource {
    val dataSource =
        Jdbc.initialize(
            config = postgresProperties.toJdbcConfig(),
        ) {
            poolName = postgresProperties.name
            metricsTrackerFactory = MicrometerMetricsTrackerFactory(Metrics.prometheusMeterRegistry)
        }
    monitor.subscribe(ApplicationStopped) {
        dataSource.close()
    }
    return dataSource
}
