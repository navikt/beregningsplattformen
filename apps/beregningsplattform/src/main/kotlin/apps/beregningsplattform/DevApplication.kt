package apps.beregningsplattform

import java.time.Year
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
import apps.beregningsplattform.oppdragsmottak.Oppdragslytter
import apps.beregningsplattform.oppdragsmottak.Oppdragsmottak
import apps.beregningsplattform.skattekortmottak.Skattekortmottak
import com.zaxxer.hikari.HikariDataSource
import com.zaxxer.hikari.metrics.micrometer.MicrometerMetricsTrackerFactory
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationStarted
import io.ktor.server.application.ApplicationStopped
import io.ktor.server.application.ApplicationStopping
import io.ktor.server.application.log
import libs.beregningcontext.BeregningContext
import libs.domene.identifikator.Gjelder
import libs.domene.identifikator.Personidentifikator
import libs.domene.stormaskinberegning.Beregningsdata
import libs.http.HttpClientFactory
import libs.jdbc.Jdbc
import libs.jdbc.isHealthy
import libs.jdbc.migrate
import libs.kotlinx.KotlinxJson
import libs.log.openLogger
import libs.oppdrag.Fagområde
import libs.oppdrag.FagsystemId
import libs.oppdrag.OppdragId
import libs.oppdrag.Oppdragstidslinje
import libs.tid.Periode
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
    val beregningContextProvider = BeregningContextProvider(dataSource)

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
    val skattekortmottak =
        Skattekortmottak(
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
            beregningContext = beregningContextProvider::beregningContext,
            migrate = ::migrate,
            oppdragslyttere =
                listOf(
                    object : Oppdragslytter {
                        private fun aar(oppdragstidslinje: Oppdragstidslinje): Year? {
                            val sistePeriode = oppdragstidslinje.lastOrNull()?.first ?: return null
                            return when (sistePeriode) {
                                is Periode.LukketPeriode -> Year.of(sistePeriode.tom.year)
                                is Periode.ÅpenPeriode -> Year.of(sistePeriode.fom.year)
                            }
                        }

                        override fun nyUtbetalingsinnsending(
                            context: BeregningContext,
                            gjelder: Gjelder,
                            oppdragId: OppdragId,
                            oppdragstidslinje: Oppdragstidslinje,
                        ) {
                            val aar = aar(oppdragstidslinje) ?: return
                            skattekortmottak.bestillSkattekort(
                                beregningContext = context,
                                personidentifikator =
                                    when (gjelder) {
                                        is Personidentifikator -> gjelder
                                    },
                                aar = aar,
                            )
                        }
                    },
                ),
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
            migrate = ::migrate,
        )

    // Rest API's
    installContentNegotiation()
    routingConfig(skattekortmottak)

    monitor.subscribe(ApplicationStarted) {
        log.info("Bruker profil: ${PropertiesConfig.applicationProperties.profile}")
        oppdragsmottak.start()
        beregningsmottak.start()
    }
    monitor.subscribe(ApplicationStopping) {
        log.info("Beregningsplattform applikasjonen stopper")
        oppdragsmottak.stop()
        beregningsmottak.stop()
        skattekortmottak.close()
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
