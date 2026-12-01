package libs.auth

import java.net.InetSocketAddress
import java.net.URI
import java.net.http.HttpClient
import java.util.Base64

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

import com.sun.net.httpserver.HttpServer
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.string.shouldNotContain

class JwtTest :
    FunSpec({
        val generator = JwkGenerator("test-issuer", "test-client")

        test("leser et gyldig token") {
            val token = generator.generate()
            val jwt = Jwt.parse(token)

            jwt.header.kid shouldBe "localhost-signer"
            jwt.header.alg shouldBe "RS256"
            jwt.claims.issuer() shouldBe "test-issuer"
            jwt.claims.audience() shouldContain "test-client"
            jwt.claims.expiresAt() shouldNotBe null
        }

        test("avviser token med to deler") {
            shouldThrow<IllegalArgumentException> {
                Jwt.parse("only.two-parts")
            }
        }

        test("verifiserer signaturen til et gyldig token") {
            val verifier = testVerifier()
            val token = generator.generate()
            val jwt = verifier.verify(token)

            jwt.claims.issuer() shouldBe "test-issuer"
        }

        test("avviser token med fire deler") {
            shouldThrow<IllegalArgumentException> {
                Jwt.parse("a.b.c.d")
            }
        }

        test("leser claims") {
            val token = generator.generate(listOf(Claim("custom_claim", "hello")))
            val claims = Jwt.parse(token).claims

            claims.issuer() shouldBe "test-issuer"
            claims.audience() shouldContain "test-client"
            claims.expiresAt() shouldNotBe null
            claims.claim("custom_claim") shouldBe "hello"
            claims.hasClaim("custom_claim") shouldBe true
            claims.hasClaim("nonexistent") shouldBe false
        }

        test("avviser utløpt token") {
            val verifier = testVerifier()
            val token = createExpiredToken()

            shouldThrow<IllegalArgumentException> {
                verifier.verify(token)
            }
        }

        test("avviser token med feil audience") {
            val verifier = testVerifier(clientId = "wrong-client")
            val token = generator.generate()

            shouldThrow<IllegalArgumentException> {
                verifier.verify(token)
            }
        }

        test("avviser token med endret payload") {
            val verifier = testVerifier()
            val token = generator.generate()
            val parts = token.split('.')
            val payload = Json.parseToJsonElement(String(Base64.getUrlDecoder().decode(parts[1]))).jsonObject
            val tamperedPayload = JsonObject(payload + ("custom_claim" to JsonPrimitive("tampered")))
            val encodedPayload = Base64.getUrlEncoder().withoutPadding().encodeToString(tamperedPayload.toString().toByteArray())
            val tampered = "${parts[0]}.$encodedPayload.${parts[2]}"

            shouldThrow<IllegalArgumentException> {
                verifier.verify(tampered)
            }
        }

        test("strengrepresentasjon av JWT og claims skjuler token og claimverdier") {
            val token = generator.generate(listOf(Claim("custom_claim", "private-claim-marker")))
            val jwt = Jwt.parse(token)
            jwt.toString() shouldNotContain token
            jwt.toString() shouldNotContain "private-claim-marker"
            jwt.claims.toString() shouldNotContain "private-claim-marker"
        }
    })

private fun createExpiredToken(): String {
    val rsaKey =
        com.nimbusds.jose.jwk.JWKSet
            .parse(TEST_JWKS)
            .getKeyByKeyId("localhost-signer") as com.nimbusds.jose.jwk.RSAKey
    val header =
        com.nimbusds.jose.JWSHeader
            .Builder(com.nimbusds.jose.JWSAlgorithm.RS256)
            .keyID("localhost-signer")
            .type(com.nimbusds.jose.JOSEObjectType.JWT)
            .build()
    val claims =
        com.nimbusds.jwt.JWTClaimsSet
            .Builder()
            .issuer("test-issuer")
            .audience("test-client")
            .expirationTime(java.util.Date(0)) // epoch = long expired
            .build()
    val signed = com.nimbusds.jwt.SignedJWT(header, claims)
    signed.sign(
        com.nimbusds.jose.crypto
            .RSASSASigner(rsaKey.toPrivateKey()),
    )
    return signed.serialize()
}

private fun testVerifier(clientId: String = "test-client"): JwtVerifier {
    val server =
        HttpServer.create(InetSocketAddress(0), 0).apply {
            createContext("/jwks") { exchange ->
                val body = TEST_JWKS.toByteArray()
                exchange.responseHeaders.add("Content-Type", "application/json")
                exchange.sendResponseHeaders(200, body.size.toLong())
                exchange.responseBody.use { it.write(body) }
                exchange.close()
            }
            start()
        }
    val jwksUrl = URI("http://localhost:${server.address.port}/jwks").toURL()
    val jwksClient = JwksClient(jwksUrl, HttpClient.newHttpClient())
    val config = TokenConfig(clientId = clientId, jwks = jwksUrl, issuer = "test-issuer")
    return JwtVerifier(jwksClient, config)
}
