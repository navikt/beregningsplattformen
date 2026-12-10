package libs.authentication

import java.net.URI

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json

import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.Application
import io.ktor.server.application.install
import io.ktor.server.auth.Authentication
import io.ktor.server.auth.authenticate
import io.ktor.server.auth.jwt.JWTCredential
import io.ktor.server.engine.ConnectorType
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import io.ktor.server.netty.NettyApplicationEngine
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.response.respond
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import org.slf4j.LoggerFactory

internal val kotlinxJsonConfig =
    Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

fun Application.module(
    config: TokenValidationConfig,
    providerName: String = AuthenticationProviderNames.AZURE,
    customValidation: (JWTCredential) -> Boolean = { true },
) {
    install(ContentNegotiation) {
        json(kotlinxJsonConfig)
    }

    install(Authentication) {
        jwt(providerName, config, LoggerFactory.getLogger("auth-test"), customValidation)
    }

    routing {
        get("/open") {
            call.respond(HttpStatusCode.OK)
        }

        authenticate(providerName) {
            get("/secure") {
                call.respond(HttpStatusCode.OK)
            }
        }
    }
}

class JwtTestServer(
    jwks: String = TEST_JWKS,
) : AutoCloseable {
    companion object {
        fun jwksEndpoint(
            app: Application,
            jwks: String = TEST_JWKS,
        ) {
            app.install(ContentNegotiation) {
                json(kotlinxJsonConfig)
            }
            app.routing {
                get("/jwks") {
                    call.respondText(jwks)
                }
            }
        }
    }

    private val server = embeddedServer(Netty, host = "127.0.0.1", port = 0) { jwksEndpoint(this, jwks) }.apply { start() }

    val config by lazy {
        TokenValidationConfig(
            jwksUrl = URI("http://127.0.0.1:${server.engine.port}/jwks").toURL(),
            issuer = "test",
            audience = "test-client",
        )
    }

    private val jwtGenerator = TestJwtGenerator(config.issuer, config.audience)

    fun generateToken() = jwtGenerator.generate()

    override fun close() = server.stop(0, 0)
}

private val NettyApplicationEngine.port: Int
    get() =
        runBlocking {
            resolvedConnectors().first { it.type == ConnectorType.HTTP }.port
        }
