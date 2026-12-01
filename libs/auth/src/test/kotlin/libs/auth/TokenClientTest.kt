package libs.auth

import java.net.URI
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

import kotlinx.coroutines.runBlocking

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.Parameters
import io.ktor.server.application.Application
import io.ktor.server.engine.ApplicationEngine
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import io.ktor.server.response.respondText
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import libs.cache.Cache
import libs.cache.TokenCache

import no.nav.utbetaling.beregning.http.HttpClientFactory
import no.nav.utbetaling.beregning.log.logger

internal class TokenClientTest :
    FunSpec({
        val tokenStatus = AtomicReference(500)
        val tokenRequests = AtomicInteger()
        val server = embeddedServer(Netty, port = 0, module = { tokenServer(tokenStatus, tokenRequests) }).apply { start() }
        val tokenUrl = URI("http://localhost:${server.engine.port}/token").toURL()

        beforeTest {
            tokenStatus.set(500)
            tokenRequests.set(0)
        }

        afterSpec {
            server.stop(0, 0)
        }

        test("returnerer avvist eller utilgjengelig ved feil fra tokenleverandøren") {
            val client = tokenClient()

            tokenStatus.set(400)
            client.getAccessToken(tokenUrl, "rejected", Parameters.Empty) shouldBe ProviderRejected(400)

            tokenStatus.set(429)
            client.getAccessToken(tokenUrl, "rate-limited", Parameters.Empty) shouldBe ProviderUnavailable(429)

            tokenStatus.set(500)
            client.getAccessToken(tokenUrl, "unavailable", Parameters.Empty) shouldBe ProviderUnavailable(500)
        }

        test("returnerer utilgjengelig når tokenleverandøren ikke kan nås") {
            val client = tokenClient()
            val unavailableUrl = URI("http://localhost:1/token").toURL()

            client.getAccessToken(unavailableUrl, "unavailable", Parameters.Empty) shouldBe ProviderUnavailable()
        }

        test("cacher OBO-tokens separat for hvert brukertoken") {

            tokenStatus.set(200)
            val azure =
                AzureTokenProvider(
                    json = kotlinxJsonConfig,
                    config =
                        AzureConfig(
                            tokenEndpoint = tokenUrl,
                            jwks = tokenUrl,
                            issuer = "test",
                            clientId = "client",
                            clientSecret = "secret",
                        ),
                    client = tokenClient(),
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
                    json = kotlinxJsonConfig,
                    config =
                        AzureConfig(
                            tokenEndpoint = tokenUrl,
                            jwks = tokenUrl,
                            issuer = "test",
                            clientId = "client",
                            clientSecret = "secret",
                        ),
                    client = tokenClient(),
                )

            azure.getClientCredentialsToken("first-scope")
            azure.getClientCredentialsToken("first-scope")
            azure.getClientCredentialsToken("second-scope")

            tokenRequests.get() shouldBe 2
        }
    })

private fun tokenClient(cache: Cache<AzureToken> = TokenCache()): TokenClient = TokenClient(HttpClientFactory.new(kotlinxJsonConfig, logger("auth-test"), retries = 0), "test", cache)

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
