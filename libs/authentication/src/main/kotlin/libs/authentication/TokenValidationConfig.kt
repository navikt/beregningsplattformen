package libs.authentication

import java.net.URL

object AuthenticationProviderNames {
    const val AZURE = "AzureAD"
}

/**
 * Forventede verdier ved validering av innkommende JWT-er.
 *
 * Brukes av Ktors JWT-oppsett i auth-modulen.
 *
 * @property audience Forventet mottaker i tokenets aud-claim.
 * @property jwksUrl Adressen som leverer offentlige signeringsnøkler i et JWKS-dokument.
 * @property issuer Forventet utsteder i tokenets iss-claim.
 */
open class TokenValidationConfig(
    open val audience: String,
    open val jwksUrl: URL,
    open val issuer: String,
)
