package libs.auth

import java.net.URL
import java.net.http.HttpClient
import java.security.interfaces.RSAPublicKey
import java.time.Duration
import java.time.Instant
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long

/**
 * Et parset JWT med header, claims, signatur og den opprinnelige tokenstrengen.
 *
 * [parse] dekoder innholdet uten å verifisere signaturen eller om tokenet er gyldig.
 * Bruk [JwtVerifier] når innholdet skal brukes til autentisering utenfor Ktors JWT-integrasjon.
 */
data class Jwt(
    val header: Header,
    val claims: Claims,
    val signatureBytes: ByteArray,
    val raw: String,
) {
    /**
     * JWT-headerens nøkkel-ID ([kid]) og oppgitte signeringsalgoritme ([alg]).
     *
     * Verifikatoren bruker disse til nøkkeloppslag og algoritmekontroll.
     * Headerverdiene alene beviser ikke at tokenet er ekte.
     */
    data class Header(
        val kid: String,
        val alg: String,
    )

    /**
     * Innholdet i JWT-payloaden, med oppslag for standardclaims og egne claims.
     *
     * Tilgangsmetodene leser verdier, men validerer dem ikke.
     * Tidsclaims uttrykkes som sekunder siden Unix-epoken.
     */
    data class Claims(
        val map: Map<String, Any?>,
    ) {
        fun audience(): List<String> = (map["aud"] as? List<*>)?.filterIsInstance<String>() ?: listOfNotNull(map["aud"] as? String)

        fun issuer(): String? = map["iss"] as? String

        fun expiresAt(): Long? = (map["exp"] as? Number)?.toLong()

        fun notBefore(): Long? = (map["nbf"] as? Number)?.toLong()

        fun issuedAt(): Long? = (map["iat"] as? Number)?.toLong()

        fun claim(name: String): String? = map[name]?.toString()

        fun hasClaim(name: String): Boolean = map.containsKey(name)

        override fun toString(): String = "Claims()"
    }

    val signedContent: ByteArray get() = raw.substringBeforeLast('.').toByteArray()

    override fun toString(): String = "Jwt(header=$header)"

    companion object {
        private val decoder = Base64.getUrlDecoder()
        private val json = Json { ignoreUnknownKeys = true }

        fun parse(token: String): Jwt {
            val parts = token.split('.')
            require(parts.size == 3) { "Invalid JWT format" }
            val header = parseHeader(token)
            val claims = parseClaims(parts[1])
            val signatureBytes = decoder.decode(parts[2])
            return Jwt(header, claims, signatureBytes, token)
        }

        private fun parseHeader(token: String): Header {
            val headerSegment = token.substringBefore('.')
            val bytes = decoder.decode(headerSegment)
            val obj = json.parseToJsonElement(String(bytes)).jsonObject
            return Header(
                kid = obj["kid"]?.jsonPrimitive?.content ?: error("missing kid"),
                alg = obj["alg"]?.jsonPrimitive?.content ?: error("missing alg"),
            )
        }

        private fun parseClaims(segment: String): Claims {
            val bytes = decoder.decode(segment)
            val obj = json.parseToJsonElement(String(bytes)).jsonObject
            val map =
                obj.entries.associate { (k, v) ->
                    k to
                        when (v) {
                            is JsonPrimitive ->
                                when {
                                    v.isString -> v.content
                                    v.content.toLongOrNull() != null -> v.long
                                    v.content.toBooleanStrictOrNull() != null -> v.boolean
                                    else -> v.content
                                }
                            is JsonArray -> v.map { it.jsonPrimitive.content }
                            else -> v.toString()
                        }
                }
            return Claims(map)
        }
    }
}

/**
 * Henter offentlige RSA-nøkler fra en JWKS-adresse for [JwtVerifier].
 *
 * Nøklene caches per `kid`. Ved ukjent nøkkel forsøker klienten å hente JWKS på nytt
 * dersom det har gått mer enn ett minutt siden forrige vellykkede henting.
 * Klienten slår opp nøkler, men verifiserer ikke tokens.
 */
class JwksClient(
    private val jwksUrl: URL,
    private val http: HttpClient,
) {
    private val keys = ConcurrentHashMap<String, RSAPublicKey>()
    private var lastFetch: Instant = Instant.MIN

    fun getKey(kid: String): RSAPublicKey {
        keys[kid]?.let { return it }
        if (Duration.between(lastFetch, Instant.now()) > Duration.ofMinutes(1)) refresh()
        return keys[kid] ?: error("Unknown kid: $kid")
    }

    private fun refresh() {
        val response =
            http.send(
                java.net.http.HttpRequest
                    .newBuilder(jwksUrl.toURI())
                    .GET()
                    .build(),
                java.net.http.HttpResponse.BodyHandlers
                    .ofString(),
            )
        val jwks = Json.parseToJsonElement(response.body()).jsonObject
        val keyArray = jwks["keys"]?.jsonArray ?: error("No keys in JWKS")
        for (key in keyArray) {
            val obj = key.jsonObject
            val kid = obj["kid"]?.jsonPrimitive?.content ?: continue
            val n = obj["n"]?.jsonPrimitive?.content ?: continue
            val e = obj["e"]?.jsonPrimitive?.content ?: continue
            keys[kid] = buildRsaKey(n, e)
        }
        lastFetch = Instant.now()
    }

    private fun buildRsaKey(
        n: String,
        e: String,
    ): RSAPublicKey {
        val modulus = java.math.BigInteger(1, Base64.getUrlDecoder().decode(n))
        val exponent = java.math.BigInteger(1, Base64.getUrlDecoder().decode(e))
        val spec = java.security.spec.RSAPublicKeySpec(modulus, exponent)
        return java.security.KeyFactory
            .getInstance("RSA")
            .generatePublic(spec) as RSAPublicKey
    }
}

/**
 * Verifiserer innkommende RS256-tokens uten å være avhengig av Ktor.
 *
 * Henter riktig offentlig nøkkel gjennom [JwksClient] og kontrollerer signaturen.
 * Validerer issuer, audience og påkrevd exp, samt nbf og forholdet mellom iat og exp når de finnes.
 * Tidskontrollene for exp og nbf tillater 30 sekunders klokkeavvik.
 * Returnerer [Jwt] ved gyldig token og kaster et unntak ved feil.
 *
 * Roller, scopes, azp og tilgang til den enkelte ressursen må kontrolleres av kalleren.
 */
class JwtVerifier(
    private val jwks: JwksClient,
    private val config: TokenConfig,
) {
    fun verify(token: String): Jwt {
        val jwt = Jwt.parse(token)
        require(jwt.header.alg == "RS256") { "Unsupported JWT algorithm" }
        val key = jwks.getKey(jwt.header.kid)
        val sig = java.security.Signature.getInstance("SHA256withRSA")
        sig.initVerify(key)
        sig.update(jwt.signedContent)
        require(sig.verify(jwt.signatureBytes)) { "Invalid signature" }
        validateClaims(jwt.claims)
        return jwt
    }

    private fun validateClaims(claims: Jwt.Claims) {
        val now = Instant.now().epochSecond
        val leeway = 30L
        require(config.clientId in claims.audience()) { "clientId not in audience" }
        val expiresAt = requireNotNull(claims.expiresAt()) { "missing exp" }
        require(expiresAt + leeway > now) { "Token expired" }
        claims.notBefore()?.let { require(it - leeway <= now) { "Token not yet valid" } }
        claims.issuedAt()?.let { require(it <= expiresAt) { "iat after exp" } }
        require(claims.issuer() == config.issuer) { "Invalid issuer" }
    }
}
