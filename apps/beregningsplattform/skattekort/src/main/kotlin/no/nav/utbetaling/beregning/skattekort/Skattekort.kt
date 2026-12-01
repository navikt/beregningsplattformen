package no.nav.utbetaling.beregning.skattekort

import javax.sql.DataSource

import io.ktor.client.plugins.logging.LogLevel
import libs.auth.AzureTokenProvider

import no.nav.utbetaling.beregning.http.HttpClientFactory
import no.nav.utbetaling.beregning.jdbc.migrate
import no.nav.utbetaling.beregning.kotlinx.KotlinxJson
import no.nav.utbetaling.beregning.log.Log
import no.nav.utbetaling.beregning.log.httpLog
import no.nav.utbetaling.beregning.skattekort.intern.SkattekortService
import no.nav.utbetaling.beregning.skattekort.intern.configFor

class Skattekort(
    dataSource: DataSource,
    config: Map<String, String> = System.getenv(),
    azureTokenProvider: AzureTokenProvider,
) : AutoCloseable {
    private val skattekortUrl = config.configFor("SKATTEKORT_API_URL")
    private val skattekortScope = config.configFor("SKATTEKORT_API_SCOPE")

    init {
        Log.info("Kjører migreringer for skattekort")
        dataSource.migrate(schema = "skattekort") {
            locations("classpath:db/migration/skattekort")
        }
        Log.info("Migreringer for skattekort er fullført")
    }

    private val httpClient = HttpClientFactory.new(KotlinxJson, httpLog, logLevel = LogLevel.NONE)

    internal val service =
        SkattekortService(
            dataSource = dataSource,
            skattekortUrl = skattekortUrl,
            skattekortScope = skattekortScope,
            azureTokenProvider = azureTokenProvider,
            httpKlient = httpClient,
        )

    override fun close() {
        httpClient.close()
    }
}
