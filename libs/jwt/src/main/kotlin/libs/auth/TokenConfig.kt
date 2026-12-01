package libs.auth

import java.net.URL

/**
 * Forventede verdier ved validering av innkommende JWT-er.
 *
 * Brukes av [JwtVerifier] og av Ktors JWT-oppsett i auth-modulen.
 *
 * @property clientId Forventet mottaker i tokenets aud-claim.
 * @property jwks Adressen som leverer offentlige signeringsnøkler i et JWKS-dokument.
 * @property issuer Forventet utsteder i tokenets iss-claim.
 */
open class TokenConfig(
    open val clientId: String,
    open val jwks: URL,
    open val issuer: String,
)
