package apps.beregningsplattform.skattekortmottak

import java.time.Year

import apps.beregningsplattform.skattekortmottak.intern.SkattekortKlient
import apps.beregningsplattform.skattekortmottak.intern.SkattekortService
import apps.beregningsplattform.skattekortmottak.intern.Skattekortbestilling
import apps.beregningsplattform.skattekortmottak.intern.configFor
import io.ktor.client.plugins.logging.LogLevel
import libs.beregningcontext.BeregningContext
import libs.domene.identifikator.Personidentifikator
import libs.http.HttpClientFactory
import libs.kotlinx.KotlinxJson
import libs.log.open
import libs.tokenclient.AzureTokenClient
import org.jdbi.v3.core.Handle

class Skattekortmottak(
    transaction: (Handle.() -> Unit) -> Unit,
    config: Map<String, String> = System.getenv(),
    azureTokenClient: AzureTokenClient,
    migrate: (schema: String, location: String) -> Unit,
) : AutoCloseable {
    private val skattekortUrl = config.configFor("SKATTEKORT_API_URL")
    private val skattekortScope = config.configFor("SKATTEKORT_API_SCOPE")

    init {
        open.info("Kjører migreringer for skattekort")
        migrate("skattekortmottak", "classpath:db/migration/skattekortmottak")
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

    fun bestillSkattekort(
        beregningContext: BeregningContext,
        personidentifikator: Personidentifikator,
        aar: Year,
    ) {
        val handle = beregningContext.handle ?: return
        Skattekortbestilling.bestillSkattekort(handle, personidentifikator, aar)
    }

    override fun close() {
        httpKlient.close()
    }
}
