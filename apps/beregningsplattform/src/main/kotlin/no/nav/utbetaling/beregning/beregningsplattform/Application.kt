package no.nav.utbetaling.beregning.beregningsplattform

import java.time.ZoneId

import beregningssammenlikner.Sammenlikningsflyt
import com.zaxxer.hikari.HikariDataSource
import com.zaxxer.hikari.metrics.micrometer.MicrometerMetricsTrackerFactory
import domene.stormaskinberegning.Beregningsdata
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationStarted
import io.ktor.server.application.ApplicationStopped
import io.ktor.server.application.ApplicationStopping
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import libs.auth.AzureTokenProvider
import libs.http.HttpClientFactory
import libs.jdbc.Jdbc
import libs.jdbc.migrate
import libs.kotlinx.KotlinxJson
import libs.log.Log
import libs.log.authLog
import libs.oppdrag.Fagområde
import libs.oppdrag.FagsystemId
import libs.oppdrag.OppdragId

import no.nav.utbetaling.beregning.beregningsmottak.Beregningslytter
import no.nav.utbetaling.beregning.beregningsmottak.Beregningsmottak
import no.nav.utbetaling.beregning.beregningsplattform.config.ApplicationState
import no.nav.utbetaling.beregning.beregningsplattform.config.PropertiesConfig
import no.nav.utbetaling.beregning.beregningsplattform.config.applicationLifecycleConfig
import no.nav.utbetaling.beregning.beregningsplattform.config.commonConfig
import no.nav.utbetaling.beregning.beregningsplattform.config.loadEnv
import no.nav.utbetaling.beregning.beregningsplattform.config.routingConfig
import no.nav.utbetaling.beregning.beregningsplattform.metrics.Metrics
import no.nav.utbetaling.beregning.oppdragsmottak.Oppdragsmottak
import no.nav.utbetaling.beregning.skattekort.Skattekort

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

    fun migrate(
        schema: String,
        location: String,
    ) {
        dataSource.migrate(schema = schema) {
            locations(location)
        }
    }

    val transactionProvider = TransactionProvider(dataSource)

    val authHttpKlient = HttpClientFactory.new(KotlinxJson, authLog)
    val azureTokenProvider =
        AzureTokenProvider(
            config = azureConfig,
            httpClient = authHttpKlient,
            logger = authLog,
        )

    val skattekort =
        Skattekort(
            transaction = transactionProvider::transaction,
            config = PropertiesConfig.configFor("skattekort"),
            azureTokenProvider = azureTokenProvider,
            migrate = ::migrate,
        )

    routingConfig(
        applicationState = applicationState,
        dataSource = dataSource,
        skattekort = skattekort,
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
                            val tidslinje = oppdragsmottak.hentOppdragstidslinje(oppdrag, beregning.tidsPktReg.atZone(ZoneId.of("Europe/Oslo")).toInstant())
                            Sammenlikningsflyt.sammenlikne(oppdrag, beregning, tidslinje)
                        }
                    },
                ),
            dataSource = dataSource,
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
