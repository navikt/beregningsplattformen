package no.nav.utbetaling.beregning.skattekort

import io.ktor.client.plugins.logging.LogLevel
import libs.auth.AzureTokenProvider
import libs.http.HttpClientFactory
import libs.kotlinx.KotlinxJson
import libs.log.Log
import libs.log.httpLog
import org.jdbi.v3.core.Handle

import no.nav.utbetaling.beregning.skattekort.intern.SkattekortKlient
import no.nav.utbetaling.beregning.skattekort.intern.SkattekortService
import no.nav.utbetaling.beregning.skattekort.intern.configFor

class Skattekort(
    transaction: (Handle.() -> Unit) -> Unit,
    config: Map<String, String> = System.getenv(),
    azureTokenProvider: AzureTokenProvider,
    migrate: (schema: String, location: String) -> Unit,
) : AutoCloseable {
    private val skattekortUrl = config.configFor("SKATTEKORT_API_URL")
    private val skattekortScope = config.configFor("SKATTEKORT_API_SCOPE")

    init {
        Log.info("Kjører migreringer for skattekort")
        migrate("skattekort", "classpath:db/migration/skattekort")
        Log.info("Migreringer for skattekort er fullført")
    }

    private val httpKlient = HttpClientFactory.new(KotlinxJson, httpLog, logLevel = LogLevel.NONE)

    internal val service =
        SkattekortService(
            transaction = transaction,
            skattekortKlient =
                SkattekortKlient(
                    skattekortUrl = skattekortUrl,
                    skattekortScope = skattekortScope,
                    azureTokenProvider = azureTokenProvider,
                    httpKlient = httpKlient,
                ),
        )

    override fun close() {
        httpKlient.close()
    }
}
