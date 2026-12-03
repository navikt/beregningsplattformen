package no.nav.utbetaling.beregning.skattekort.intern

import java.net.URI
import java.util.concurrent.CopyOnWriteArrayList

import com.zaxxer.hikari.HikariDataSource
import io.ktor.client.HttpClient
import io.ktor.client.plugins.logging.LogLevel
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import io.ktor.server.request.receiveText
import io.ktor.server.response.respondText
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import libs.auth.AzureConfig
import libs.auth.AzureTokenProvider
import libs.auth.TokenClient
import libs.http.HttpClientFactory
import libs.kotlinx.KotlinxJson
import libs.log.httpLog

internal const val SYNTETISK_PERSONIDENT = "27819697588"
internal const val SKATTEKORT_SCOPE = "api://skattekort/.default"
internal const val BESTILLING_JSON = """{"personIdent":"27819697588","aar":2026}"""
internal const val SKATTEKORT_JSON =
    """{"fnr":"27819697588","inntektsaar":2026,"kilde":"SKE","identifikator":42,"utstedtDato":"2026-01-15","resultatForSkattekort":null,"forskuddstrekkList":[{"trekkode":"loennFraNAV","prosentkort":{"prosentSats":25.75,"antallMaanederForTrekk":10.5}}],"tillegsopplysningList":["oppholdPaaSvalbard"]}"""

internal data class MottattBestilling(
    val autorisasjon: String?,
    val innholdstype: String?,
    val innhold: String,
)

internal class SkattekortTestmiljoe : AutoCloseable {
    val tokenforespoersler = CopyOnWriteArrayList<String>()
    val bestillinger = CopyOnWriteArrayList<MottattBestilling>()

    @Volatile
    var tokenstatus = HttpStatusCode.OK

    @Volatile
    var bestillingsstatus = HttpStatusCode.Accepted

    val httpKlient: HttpClient =
        HttpClientFactory.new(
            KotlinxJson,
            httpLog,
            logLevel = LogLevel.NONE,
            retries = 0,
            requestTimeoutMs = 2_000,
            connectionTimeoutMs = 1_000,
        )
    private val dataSource = HikariDataSource()
    private val server =
        embeddedServer(Netty, port = 0) {
            routing {
                post("/token") {
                    tokenforespoersler.add(call.receiveText())
                    call.respondText(
                        """{"access_token":"syntetisk-token","expires_in":3600}""",
                        ContentType.Application.Json,
                        tokenstatus,
                    )
                }
                post("/api/v1/skattekort/bestille") {
                    bestillinger.add(
                        MottattBestilling(
                            call.request.headers["Authorization"],
                            call.request.headers["Content-Type"],
                            call.receiveText(),
                        ),
                    )
                    call.respondText("{}", ContentType.Application.Json, bestillingsstatus)
                }
            }
        }
    lateinit var url: String
        private set

    suspend fun start() {
        server.start()
        url = "http://localhost:${server.engine.resolvedConnectors().single().port}"
    }

    fun nullstill() {
        tokenforespoersler.clear()
        bestillinger.clear()
        tokenstatus = HttpStatusCode.OK
        bestillingsstatus = HttpStatusCode.Accepted
    }

    fun tokenleverandoer(tokenUrl: String = "$url/token"): AzureTokenProvider =
        AzureTokenProvider(
            KotlinxJson,
            AzureConfig(
                tokenEndpoint = URI(tokenUrl).toURL(),
                jwks = URI("$url/jwks").toURL(),
                issuer = "syntetisk-utsteder",
                clientId = "syntetisk-klient",
                clientSecret = "syntetisk-hemmelighet",
            ),
            TokenClient(httpKlient, "skattekort-test"),
        )

    fun service(
        skattekortUrl: String = url,
        tokenUrl: String = "$url/token",
    ): SkattekortService =
        SkattekortService(
            dataSource,
            skattekortUrl,
            SKATTEKORT_SCOPE,
            tokenleverandoer(tokenUrl),
            httpKlient,
        )

    override fun close() {
        httpKlient.close()
        dataSource.close()
        server.stop(0, 0)
    }
}
