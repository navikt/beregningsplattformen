package no.nav.utbetaling.beregning.beregningsplattform

import java.time.ZoneId

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

import beregningssammenlikner.Sammenlikningsflyt
import com.zaxxer.hikari.HikariDataSource
import com.zaxxer.hikari.metrics.micrometer.MicrometerMetricsTrackerFactory
import domene.stormaskinberegning.Beregningsdata
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationStarted
import io.ktor.server.application.ApplicationStopped
import io.ktor.server.application.ApplicationStopping
import io.ktor.server.auth.authenticate
import io.ktor.server.routing.routing
import libs.auth.AuthenticationProviderNames
import libs.http.HttpClientFactory
import libs.jdbc.Jdbc
import libs.jdbc.isHealthy
import libs.jdbc.migrate
import libs.kotlinx.KotlinxJson
import libs.log.Log
import libs.log.authLog
import libs.oppdrag.Fagområde
import libs.oppdrag.FagsystemId
import libs.oppdrag.OppdragId
import libs.tokenclient.AzureTokenClient

import no.nav.utbetaling.beregning.beregningsmottak.Beregningslytter
import no.nav.utbetaling.beregning.beregningsmottak.Beregningsmottak
import no.nav.utbetaling.beregning.beregningsplattform.config.ApplicationState
import no.nav.utbetaling.beregning.beregningsplattform.config.PropertiesConfig
import no.nav.utbetaling.beregning.beregningsplattform.config.installAzureAuthentication
import no.nav.utbetaling.beregning.beregningsplattform.config.installContentNegotiation
import no.nav.utbetaling.beregning.beregningsplattform.config.installNaisRoutes
import no.nav.utbetaling.beregning.beregningsplattform.metrics.Metrics
import no.nav.utbetaling.beregning.oppdragsmottak.Oppdragsmottak
import no.nav.utbetaling.beregning.skattekort.Skattekort
import no.nav.utbetaling.beregning.skattekort.skattekortApi

internal fun Application.devApplication(applicationState: ApplicationState) {
    // Database
    val dataSource = initializeDatabase(PropertiesConfig.postgresProperties)

    fun migrate(
        schema: String,
        location: String,
    ) {
        dataSource.migrate(schema = schema) {
            locations(location)
        }
    }

    val transactionProvider = TransactionProvider(dataSource)

    installNaisRoutes(applicationState, readynessCheck = {
        withContext(Dispatchers.IO) { dataSource.isHealthy() }
    })

    // Auth
    val azureConfig = PropertiesConfig.azureAdProperties.toTokenValidationConfig()
    installAzureAuthentication(azureConfig)

    val authHttpKlient = HttpClientFactory.new(KotlinxJson, authLog)
    val azureTokenClient =
        AzureTokenClient(
            config = PropertiesConfig.azureAdProperties.toAzureTokenClientConfig(),
            httpClient = authHttpKlient,
            logger = authLog,
        )

    // Modules
    val skattekort =
        Skattekort(
            transaction = transactionProvider::transaction,
            config = PropertiesConfig.configFor("skattekort"),
            azureTokenClient = azureTokenClient,
            migrate = ::migrate,
        )

    val oppdragsmottak =
        Oppdragsmottak(
            config = PropertiesConfig.configFor("oppdragsmottak"),
            meterRegistry = Metrics.prometheusMeterRegistry,
            transaction = transactionProvider::transaction,
            migrate = ::migrate,
        )

    val beregningsmottak =
        Beregningsmottak(
            config = PropertiesConfig.configFor("beregningsmottak"),
            beregningslyttere =
                listOf(
                    object : Beregningslytter {
                        override fun nyBeregning(beregning: Beregningsdata) {
                            Log.info("Mottatt ny beregning fra stormaskin")
                            val oppdrag =
                                beregning.beregningsdetaljer.beregningsdetalj
                                    .map { OppdragId(Fagområde(it.kodeFagomraade), FagsystemId(it.fagsystemId)) }
                                    .toSet()
                            runCatching {
                                oppdragsmottak.hentOppdragstidslinje(oppdrag, beregning.tidsPktReg.atZone(ZoneId.of("Europe/Oslo")).toInstant())
                            }.onFailure {
                                Log.error("Feil ved sammenlikning av oppdrag ${it.message}")
                            }.onSuccess { tidslinje ->
                                Sammenlikningsflyt.sammenlikne(oppdrag, beregning, tidslinje)
                            }
                        }
                    },
                ),
            dataSource = dataSource,
        )

    // Rest API's
    installContentNegotiation()
    routing {
        authenticate(AuthenticationProviderNames.AZURE) {
            skattekortApi(skattekort)
        }
    }

    monitor.subscribe(ApplicationStarted) {
        Log.info("Bruker profil: ${PropertiesConfig.applicationProperties.profile}")
        oppdragsmottak.start()
        beregningsmottak.start()
    }
    monitor.subscribe(ApplicationStopping) {
        Log.info("Beregningsplattform applikasjonen stopper")
        oppdragsmottak.stop()
        beregningsmottak.stop()
        skattekort.close()
        authHttpKlient.close()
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
