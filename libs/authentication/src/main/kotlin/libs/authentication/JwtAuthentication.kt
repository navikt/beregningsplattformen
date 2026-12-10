package libs.authentication

import java.util.concurrent.TimeUnit

import kotlinx.coroutines.CancellationException

import com.auth0.jwk.JwkProvider
import com.auth0.jwk.JwkProviderBuilder
import com.auth0.jwk.SigningKeyNotFoundException
import io.ktor.server.auth.AuthenticationConfig
import io.ktor.server.auth.jwt.JWTCredential
import io.ktor.server.auth.jwt.JWTPrincipal
import org.slf4j.Logger

import io.ktor.server.auth.jwt.jwt as ktorJwt

/**
 * Registrerer en navngitt JWT-leverandør i Ktors Authentication-plugin.
 *
 * Brukes sammen med `authenticate(name)` for å beskytte ruter. Ktors JWT-integrasjon sjekker
 * signatur, issuer, audience og tidsclaims med offentlige nøkler fra JWKS.
 * [customValidation] kan stille ekstra krav til claims, for eksempel roller, scopes eller azp.
 * Funksjonen bruker Ktors JWT-verifikator.
 */
fun AuthenticationConfig.jwt(
    name: String,
    config: TokenValidationConfig,
    logger: Logger,
    customValidation: (JWTCredential) -> Boolean = { true },
) {
    val cachedProvider =
        JwkProviderBuilder(config.jwksUrl)
            .cached(10, 24, TimeUnit.HOURS)
            .rateLimited(10, 1, TimeUnit.MINUTES)
            .build()
    val jwkProvider =
        JwkProvider { kid ->
            if (kid.isNullOrBlank()) throw SigningKeyNotFoundException("Missing signing key ID", null)
            cachedProvider.get(kid).also { key ->
                if (key.type != "RSA" || (key.algorithm != null && key.algorithm != "RS256")) {
                    throw SigningKeyNotFoundException("Unsupported signing key", null)
                }
            }
        }
    ktorJwt(name) {
        realm = name
        verifier(jwkProvider, config.issuer) {
            withAudience(config.audience)
            withClaimPresence("exp")
            acceptLeeway(30)
            ignoreIssuedAt()
        }
        validate { credential ->
            try {
                val expiresAt = requireNotNull(credential.payload.expiresAt) { "Missing exp" }
                require(credential.payload.issuedAt?.after(expiresAt) != true) { "iat after exp" }
                if (!customValidation(credential)) {
                    logger.warn("Custom validation failed")
                    return@validate null
                }
                JWTPrincipal(credential.payload)
            } catch (cause: CancellationException) {
                throw cause
            } catch (cause: Exception) {
                logger.warn("Token validation failed (${cause::class.simpleName})")
                null
            }
        }
    }
}
