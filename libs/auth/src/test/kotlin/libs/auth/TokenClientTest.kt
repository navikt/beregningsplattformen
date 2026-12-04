package libs.auth

import java.net.URI
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

import kotlinx.coroutines.runBlocking

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.Parameters
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.Application
import io.ktor.server.engine.ApplicationEngine
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import io.ktor.server.response.respondText
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import org.slf4j.LoggerFactory

internal class TokenClientTest :
    FunSpec({
        val tokenStatus = AtomicReference(500)
        val tokenRequests = AtomicInteger()
        val server = embeddedServer(Netty, port = 0, module = { tokenServer(tokenStatus, tokenRequests) }).apply { start() }
        val tokenUrl = URI("http://localhost:${server.engine.port}/token").toURL()
        val httpClient =
            HttpClient(CIO) {
                install(ContentNegotiation) {
                    json(kotlinxJsonConfig)
                }
            }

        beforeTest {
            tokenStatus.set(500)
            tokenRequests.set(0)
        }

        afterSpec {
            try {
                httpClient.close()
            } finally {
                server.stop(0, 0)
            }
        }

        test("returnerer avvist eller utilgjengelig ved feil fra tokenleverandøren") {
            val client = tokenClient(httpClient)

            tokenStatus.set(400)
            client.getAccessToken(tokenUrl, "rejected", Parameters.Empty) shouldBe ProviderRejected(400)

            tokenStatus.set(429)
            client.getAccessToken(tokenUrl, "rate-limited", Parameters.Empty) shouldBe ProviderUnavailable(429)

            tokenStatus.set(500)
            client.getAccessToken(tokenUrl, "unavailable", Parameters.Empty) shouldBe ProviderUnavailable(500)
        }

        test("returnerer utilgjengelig når tokenleverandøren ikke kan nås") {
            val client = tokenClient(httpClient)
            val unavailableUrl = URI("http://localhost:1/token").toURL()

            client.getAccessToken(unavailableUrl, "unavailable", Parameters.Empty) shouldBe ProviderUnavailable()
        }

        test("cacher OBO-tokens separat for hvert brukertoken") {

            tokenStatus.set(200)
            val azure =
                AzureTokenProvider(
                    config =
                        AzureConfig(
                            tokenEndpoint = tokenUrl,
                            jwks = tokenUrl,
                            issuer = "test",
                            clientId = "client",
                            clientSecret = "secret",
                        ),
                    logger = LoggerFactory.getLogger("auth-test"),
                    httpClient = httpClient,
                )

            azure.getOnBehalfOfToken("first-assertion", "scope")
            azure.getOnBehalfOfToken("first-assertion", "scope")
            azure.getOnBehalfOfToken("second-assertion", "scope")

            tokenRequests.get() shouldBe 2
        }

        test("cacher M2M-tokens separat for hvert scope") {
            tokenStatus.set(200)
            val azure =
                AzureTokenProvider(
                    config =
                        AzureConfig(
                            tokenEndpoint = tokenUrl,
                            jwks = tokenUrl,
                            issuer = "test",
                            clientId = "client",
                            clientSecret = "secret",
                        ),
                    logger = LoggerFactory.getLogger("auth-test"),
                    httpClient = httpClient,
                )

            azure.getClientCredentialsToken("first-scope")
            azure.getClientCredentialsToken("first-scope")
            azure.getClientCredentialsToken("second-scope")

            tokenRequests.get() shouldBe 2
        }
    })

private fun tokenClient(httpClient: HttpClient): TokenClient =
    TokenClient(
        http = httpClient,
        name = "test",
        logger = LoggerFactory.getLogger("auth-test"),
    )

private fun Application.tokenServer(
    tokenStatus: AtomicReference<Int>,
    tokenRequests: AtomicInteger,
) {
    routing {
        post("/token") {
            tokenRequests.incrementAndGet()
            call.respondText(
                """{"expires_in":3600,"access_token":"token"}""",
                status = HttpStatusCode.fromValue(tokenStatus.get()),
                contentType = ContentType.Application.Json,
            )
        }
    }
}

private val ApplicationEngine.port: Int
    get() = runBlocking { resolvedConnectors().first().port }
