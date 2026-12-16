package apps.beregningsplattform.skattekort

import javax.sql.DataSource

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

import apps.beregningsplattform.skattekort.intern.SkattekortKlient
import apps.beregningsplattform.skattekort.intern.SkattekortUtsending
import apps.beregningsplattform.skattekort.intern.SkattekortUtsendingsmetrikker
import apps.beregningsplattform.skattekort.intern.configFor
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.HttpRequestRetry
import io.ktor.client.plugins.HttpRequestRetryEvent
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.serialization.kotlinx.json.json
import io.micrometer.core.instrument.MeterRegistry
import libs.kotlinx.KotlinxJson
import libs.tokenclient.AzureTokenClientConfig
import org.jdbi.v3.core.Jdbi

class SkattekortUtsender(
    dataSource: DataSource,
    config: Map<String, String>,
    meterRegistry: MeterRegistry,
    azureTokenClientConfig: AzureTokenClientConfig,
) : AutoCloseable {
    private val metrikker = SkattekortUtsendingsmetrikker(meterRegistry)
    private val httpKlient =
        HttpClient(CIO) {
            followRedirects = false
            install(ContentNegotiation) { json(KotlinxJson) }
            install(HttpRequestRetry) {
                retryOnServerErrors(maxRetries = 3)
                retryOnException(maxRetries = 3, retryOnTimeout = true)
                exponentialDelay()
            }
        }.also { klient ->
            klient.monitor.subscribe(HttpRequestRetryEvent) { metrikker.registrerHttpOmforsoek() }
        }
    private val klient =
        SkattekortKlient.forUtsending(
            config.configFor("SKATTEKORT_API_URL"),
            config.configFor("SKATTEKORT_API_SCOPE"),
            azureTokenClientConfig,
            httpKlient,
        )
    private val utsending = SkattekortUtsending(Jdbi.create(dataSource), klient, metrikker::registrer, meterRegistry)
    private val livssyklus = SupervisorJob()

    fun startKoemaaling() {
        CoroutineScope(Dispatchers.Default + livssyklus).launch {
            metrikker.oppdaterKoestatus(utsending::koestatus)
        }
    }

    suspend fun toem() = utsending.toem()

    override fun close() {
        runBlocking {
            livssyklus.cancelAndJoin()
            httpKlient.close()
            httpKlient.coroutineContext[Job]?.join()
            utsending.close()
        }
    }
}
