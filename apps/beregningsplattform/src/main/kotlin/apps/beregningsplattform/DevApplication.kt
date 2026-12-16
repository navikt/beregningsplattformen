package apps.beregningsplattform

import java.time.ZoneId

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

import apps.beregningsplattform.beregningsmottak.Beregningslytter
import apps.beregningsplattform.beregningsmottak.Beregningsmottak
import apps.beregningsplattform.beregningssammenlikner.Sammenlikningsflyt
import apps.beregningsplattform.config.ApplicationState
import apps.beregningsplattform.config.Profile
import apps.beregningsplattform.config.PropertiesConfig
import apps.beregningsplattform.config.installAzureAuthentication
import apps.beregningsplattform.config.installContentNegotiation
import apps.beregningsplattform.config.installNaisRoutes
import apps.beregningsplattform.config.routingConfig
import apps.beregningsplattform.metrics.Metrics
import apps.beregningsplattform.oppdragsmottak.Oppdragsmottak
import apps.beregningsplattform.skattekort.SkattekortMottak
import com.zaxxer.hikari.HikariDataSource
import com.zaxxer.hikari.metrics.micrometer.MicrometerMetricsTrackerFactory
import domene.stormaskinberegning.Beregningsdata
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationStarted
import io.ktor.server.application.ApplicationStopped
import io.ktor.server.application.ApplicationStopping
import io.ktor.server.application.log
import libs.http.HttpClientFactory
import libs.jdbc.Jdbc
import libs.jdbc.isHealthy
import libs.jdbc.migrate
import libs.kotlinx.KotlinxJson
import libs.log.openLogger
import libs.oppdrag.Fagområde
import libs.oppdrag.FagsystemId
import libs.oppdrag.OppdragId
import libs.tokenclient.AzureTokenClient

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

    val authClientLogger = openLogger("apps.beregningsplattform.tokenclient")
    val authHttpKlient = HttpClientFactory.new(KotlinxJson, authClientLogger)
    val azureTokenClient =
        AzureTokenClient(
            config = PropertiesConfig.azureAdProperties.toAzureTokenClientConfig(),
            httpClient = authHttpKlient,
            logger = authClientLogger,
        )

    // Modules
    val skattekort =
        SkattekortMottak(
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
                            log.info("Mottatt ny beregning fra stormaskin")
                            val oppdrag =
                                beregning.beregningsdetaljer.beregningsdetalj
                                    .map { OppdragId(Fagområde(it.kodeFagomraade), FagsystemId(it.fagsystemId)) }
                                    .toSet()
                            runCatching {
                                oppdragsmottak.hentOppdragstidslinje(oppdrag, beregning.tidsPktReg.atZone(ZoneId.of("Europe/Oslo")).toInstant())
                            }.onFailure {
                                log.error("Feil ved sammenlikning av oppdrag ${it.message}")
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
    routingConfig(skattekort)

    registrerDevLivssyklus(
        start = {
            log.info("Bruker profil: ${PropertiesConfig.applicationProperties.profile}")
            oppdragsmottak.start()
            beregningsmottak.start()
            if (PropertiesConfig.applicationProperties.profile == Profile.DEV) {
                skattekort.startUtsending(
                    dataSource,
                    Metrics.prometheusMeterRegistry,
                    PropertiesConfig.azureAdProperties.toAzureTokenClientConfig(),
                )
            }
        },
        stopp = {
            log.info("Beregningsplattform applikasjonen stopper")
            skattekort.close()
            oppdragsmottak.stop()
            beregningsmottak.stop()
            authHttpKlient.close()
        },
    )
}

internal fun Application.registrerDevLivssyklus(
    start: () -> Unit,
    stopp: () -> Unit,
) {
    monitor.subscribe(ApplicationStarted) { start() }
    monitor.subscribe(ApplicationStopping) { stopp() }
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
