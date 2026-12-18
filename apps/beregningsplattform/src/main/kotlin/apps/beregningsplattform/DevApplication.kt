package apps.beregningsplattform

import java.time.ZoneId

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

import apps.beregningsplattform.beregningsmottak.Beregningslytter
import apps.beregningsplattform.beregningsmottak.Beregningsmottak
import apps.beregningsplattform.beregningssammenlikner.Sammenlikningsflyt
import apps.beregningsplattform.config.ApplicationState
import apps.beregningsplattform.config.PropertiesConfig
import apps.beregningsplattform.config.installAzureAuthentication
import apps.beregningsplattform.config.installContentNegotiation
import apps.beregningsplattform.config.installNaisRoutes
import apps.beregningsplattform.config.routingConfig
import apps.beregningsplattform.metrics.Metrics
import apps.beregningsplattform.oppdragsmottak.Oppdragsmottak
import apps.beregningsplattform.skattekort.Skattekort
import apps.beregningsplattform.skattekort.SkattekortInternalService
import com.zaxxer.hikari.HikariDataSource
import com.zaxxer.hikari.metrics.micrometer.MicrometerMetricsTrackerFactory
import domene.identifikator.Personidentifikator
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
        Skattekort(
            transaction = transactionProvider::transaction,
            config = PropertiesConfig.configFor("skattekort"),
            azureTokenClient = azureTokenClient,
            migrate = ::migrate,
        )

    val skattekortInternalService = SkattekortInternalService()
    val oppdragsmottak =
        Oppdragsmottak(
            config = PropertiesConfig.configFor("oppdragsmottak"),
            meterRegistry = Metrics.prometheusMeterRegistry,
            transaction = transactionProvider::transaction,
            bestillSkattekort = skattekortInternalService::bestillSkattekort,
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
                                val tidslinje =
                                    oppdragsmottak.hentOppdragstidslinje(oppdrag, beregning.tidsPktReg.atZone(ZoneId.of("Europe/Oslo")).toInstant())
                                val skattekort =
                                    if (tidslinje.isEmpty()) {
                                        null
                                    } else {
                                        transactionProvider.transaction {
                                            //TODO: Det her bør nok inn i en egen dings sammen med trekkvedtak og slikt. La oss snakke sammen.
                                            skattekortInternalService.hentSkattekort(
                                                this,
                                                Personidentifikator(beregning.oppdragGjelder),
                                                beregning.tidsPktReg,
                                            )
                                        }
                                    }
                                tidslinje to skattekort
                            }.onFailure {
                                log.error("Feil ved henting av grunnlag for sammenlikning av oppdrag: ${it.javaClass.simpleName}")
                            }.onSuccess { (tidslinje, skattekort) ->
                                Sammenlikningsflyt.sammenlikne(oppdrag, beregning, tidslinje, skattekort)
                            }
                        }
                    },
                ),
            dataSource = dataSource,
        )

    // Rest API's
    installContentNegotiation()
    routingConfig(skattekort)

    monitor.subscribe(ApplicationStarted) {
        log.info("Bruker profil: ${PropertiesConfig.applicationProperties.profile}")
        oppdragsmottak.start()
        beregningsmottak.start()
    }
    monitor.subscribe(ApplicationStopping) {
        log.info("Beregningsplattform applikasjonen stopper")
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
