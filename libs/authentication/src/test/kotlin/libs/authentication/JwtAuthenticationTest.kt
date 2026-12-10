package libs.authentication

import kotlinx.coroutines.runBlocking

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.get
import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.testing.TestApplication

internal class JwtAuthenticationTest :
    FunSpec({

        val jwtTestServer = JwtTestServer()
        val ktor = TestApplication { application { module(jwtTestServer.config) } }.apply { runBlocking { start() } }

        val client =
            ktor.createClient {
                install(ContentNegotiation) {
                    json(kotlinxJsonConfig)
                }
            }

        test("tillater kall til åpen rute") {
            val res =
                client.get("/open")

            res.status shouldBe HttpStatusCode.OK
        }

        test("avviser kall til beskyttet rute uten token") {
            val res =
                client.get("/secure")

            res.status shouldBe HttpStatusCode.Unauthorized
        }

        test("tillater kall til beskyttet rute med gyldig token") {
            val res =
                client.get("/secure") {
                    bearerAuth(jwtTestServer.generateToken())
                }

            res.status shouldBe HttpStatusCode.OK
        }
    })
