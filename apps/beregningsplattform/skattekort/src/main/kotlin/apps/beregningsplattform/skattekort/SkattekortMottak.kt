package apps.beregningsplattform.skattekort

import javax.sql.DataSource

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

import apps.beregningsplattform.skattekort.intern.SkattekortKlient
import apps.beregningsplattform.skattekort.intern.SkattekortService
import apps.beregningsplattform.skattekort.intern.SkattekortUtsending
import apps.beregningsplattform.skattekort.intern.SkattekortUtsendingsmetrikker
import apps.beregningsplattform.skattekort.intern.configFor
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.HttpRequestRetry
import io.ktor.client.plugins.HttpRequestRetryEvent
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.logging.LogLevel
import io.ktor.serialization.kotlinx.json.json
import io.micrometer.core.instrument.MeterRegistry
import libs.http.HttpClientFactory
import libs.kotlinx.KotlinxJson
import libs.log.open
import libs.tokenclient.AzureTokenClient
import libs.tokenclient.AzureTokenClientConfig
import org.jdbi.v3.core.Handle
import org.jdbi.v3.core.Jdbi

class SkattekortMottak(
    transaction: (Handle.() -> Unit) -> Unit,
    config: Map<String, String> = System.getenv(),
    azureTokenClient: AzureTokenClient,
    migrate: (schema: String, location: String) -> Unit,
) : AutoCloseable {
    private val skattekortUrl = config.configFor("SKATTEKORT_API_URL")
    private val skattekortScope = config.configFor("SKATTEKORT_API_SCOPE")
    private val utsendingAktivert = config["SKATTEKORT_UTSENDING_AKTIVERT"]?.toBooleanStrictOrNull() == true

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

    private class Utsendingsjobb(
        val jobb: Job,
        val klient: HttpClient,
    )

    private var utsendingsjobb: Utsendingsjobb? = null
    private var lukket = false

    @Synchronized
    fun startUtsending(
        dataSource: DataSource,
        meterRegistry: MeterRegistry,
        azureTokenClientConfig: AzureTokenClientConfig,
    ) {
        if (!utsendingAktivert || lukket || utsendingsjobb != null) return

        val metrikker = SkattekortUtsendingsmetrikker(meterRegistry)
        val utsendingsklient =
            HttpClient(CIO) {
                followRedirects = false
                install(ContentNegotiation) { json(KotlinxJson) }
                install(HttpRequestRetry) {
                    retryOnServerErrors(maxRetries = 3)
                    retryOnException(maxRetries = 3, retryOnTimeout = true)
                    exponentialDelay()
                }
            }.also { klient ->
                klient.monitor.subscribe(HttpRequestRetryEvent) { metrikker.registrerHttpOmforsøk() }
            }
        val klient = SkattekortKlient.forUtsending(skattekortUrl, skattekortScope, azureTokenClientConfig, utsendingsklient)
        val utsending = SkattekortUtsending(Jdbi.create(dataSource), klient, metrikker::registrer)
        val jobb =
            CoroutineScope(Dispatchers.Default).launch {
                launch { metrikker.oppdaterKøstatus(utsending::koestatus) }
                utsending.kjør()
            }
        utsendingsjobb = Utsendingsjobb(jobb, utsendingsklient)
    }

    @Synchronized
    override fun close() {
        if (lukket) return
        lukket = true
        utsendingsjobb?.let {
            runBlocking { it.jobb.cancelAndJoin() }
            it.klient.close()
        }
        httpKlient.close()
    }
}
