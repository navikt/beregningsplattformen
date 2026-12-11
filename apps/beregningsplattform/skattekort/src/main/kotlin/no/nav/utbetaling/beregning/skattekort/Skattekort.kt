package no.nav.utbetaling.beregning.skattekort

import io.ktor.client.plugins.logging.LogLevel
import libs.http.HttpClientFactory
import libs.kotlinx.KotlinxJson
import libs.log.open
import libs.tokenclient.AzureTokenClient
import org.jdbi.v3.core.Handle

import no.nav.utbetaling.beregning.skattekort.intern.SkattekortKlient
import no.nav.utbetaling.beregning.skattekort.intern.SkattekortService
import no.nav.utbetaling.beregning.skattekort.intern.configFor

class Skattekort(
    transaction: (Handle.() -> Unit) -> Unit,
    config: Map<String, String> = System.getenv(),
    azureTokenClient: AzureTokenClient,
    migrate: (schema: String, location: String) -> Unit,
) : AutoCloseable {
    private val skattekortUrl = config.configFor("SKATTEKORT_API_URL")
    private val skattekortScope = config.configFor("SKATTEKORT_API_SCOPE")

    init {
        open.info("Kjører migreringer for skattekort")
        migrate("skattekort", "classpath:db/migration/skattekort")
        open.info("Migreringer for skattekort er fullført")
    }

    private val httpKlient = HttpClientFactory.new(KotlinxJson, logger = open, logLevel = LogLevel.NONE)

    internal val service =
        SkattekortService(
            transaction = transaction,
            skattekortKlient =
                SkattekortKlient(
                    skattekortUrl = skattekortUrl,
                    skattekortScope = skattekortScope,
                    azureTokenClient = azureTokenClient,
                    httpKlient = httpKlient,
                ),
        )

    override fun close() {
        httpKlient.close()
    }
}
