package libs.authorization

import com.auth0.jwt.exceptions.JWTDecodeException
import io.ktor.server.application.ApplicationCall
import io.ktor.server.auth.jwt.JWTPrincipal
import io.ktor.server.auth.principal

/**
 * Brukerkontekst fra et validert Entra ID-token, uten avhengighet til Ktor i selve typen.
 *
 * [groupIds] inneholder gruppe-ID-ene i tokenet, ikke en fullstendig oversikt over brukerens grupper.
 * Ikke logg innholdet i konteksten.
 */
class EntraUser internal constructor(
    val navIdent: String,
    val groupIds: Set<String>,
)

/**
 * Henter NAV-ident og gruppe-ID-er på en rute med obligatorisk Entra ID-autentisering.
 *
 * Manglende eller feilformede grupper gir et tomt sett. Funksjonen gir ingen tilgang i seg selv.
 *
 * @return Brukerkonteksten, eller `null` hvis Ktor ikke har satt en principal, tokenet ikke kan
 *     representere en bruker eller `NAVident` mangler eller er blank. `null` betyr ikke at kallet er M2M.
 */
fun ApplicationCall.entraUserOrNull(): EntraUser? = principal<JWTPrincipal>()?.entraUserOrNull()

internal fun JWTPrincipal.entraUserOrNull(): EntraUser? {
    val navIdent = userNavIdentOrNull() ?: return null
    return EntraUser(navIdent, stringListClaim("groups").toSet())
}

/**
 * Henter den validerte principalen fra Ktor og krever at tilgangsregelen er oppfylt.
 *
 * Bruk funksjonen på ruter med obligatorisk autentisering der bare Entra ID-provideren
 * kan sette en [JWTPrincipal]. Funksjonen validerer ikke tokenet på nytt.
 *
 * @param rule Tilgangsregelen for ruta.
 * @throws IllegalStateException hvis Ktor ikke har satt en [JWTPrincipal].
 * @throws AuthorizationException hvis [rule] returnerer `false`.
 */
fun ApplicationCall.requireAccess(rule: JWTPrincipal.() -> Boolean) {
    val authenticatedPrincipal =
        checkNotNull(principal<JWTPrincipal>()) {
            "Expected an authenticated Entra ID JWT principal"
        }
    authenticatedPrincipal.requireAccess(rule)
}

/**
 * Krever at hele tilgangsregelen er oppfylt for en [JWTPrincipal] fra Ktors Entra ID-autentisering.
 *
 * Kombiner sjekkene med `||` for alternativer og `&&` når flere krav må oppfylles.
 *
 * @param rule Tilgangsregelen for ruta.
 * @throws AuthorizationException hvis [rule] returnerer `false`.
 */
fun JWTPrincipal.requireAccess(rule: JWTPrincipal.() -> Boolean) {
    if (!rule()) throw AuthorizationException()
}

/**
 * Sjekker om et M2M-token (`idtyp == "app"`) inneholder rollen i `roles`.
 *
 * Bruk [JWTPrincipal] fra en Ktor-rute som krever Entra ID-autentisering.
 * Denne funksjonen validerer ikke tokenet. Hent tilgangskrav fra kode eller konfigurasjon, ikke fra forespørselen.
 *
 * Kombiner sjekkene med `||` for alternativer og `&&` når flere krav må oppfylles. For eksempel:
 * ```
 * val hasAccess = principal.hasAppRole(requiredRole) ||
 *     (principal.hasDelegatedScope(requiredScope) && principal.hasUserGroup(requiredGroupId))
 * ```
 *
 * @param role Rollen ruta krever, for eksempel `reports.read`.
 * @return `true` ved eksakt treff for et M2M-token, ellers `false`.
 * @throws IllegalArgumentException hvis [role] er tom eller bare inneholder blanktegn.
 */
fun JWTPrincipal.hasAppRole(role: String): Boolean {
    require(role.isNotBlank()) { "Required application role must not be blank" }
    return payload.getClaim("idtyp").asString() == "app" && role in stringListClaim("roles")
}

/**
 * Sjekker gruppemedlemskap på [JWTPrincipal] fra et validert Entra ID-token for en Nav-ansatt.
 *
 * Apptokens avvises. Brukertokenet må ha en ikke-tom `NAVident` og inneholde gruppe-ID-en i `groups`.
 * Gruppesjekken sier ikke om brukeren har tilgang til en bestemt ressurs.
 *
 * @param groupId Entra ID-gruppens ID, ikke gruppenavnet.
 * @return `true` ved eksakt gruppetreff for et token som oppfyller kravene, ellers `false`.
 * @throws IllegalArgumentException hvis [groupId] er tom eller bare inneholder blanktegn.
 * @see hasAppRole
 */
fun JWTPrincipal.hasUserGroup(groupId: String): Boolean {
    require(groupId.isNotBlank()) { "Required group ID must not be blank" }
    return userNavIdentOrNull() != null && groupId in stringListClaim("groups")
}

/**
 * Sjekker etter et delegert scope på [JWTPrincipal] fra et validert Entra ID-token.
 *
 * Apptokens avvises. For et token på vegne av en bruker (OBO) sjekker funksjonen
 * om den mellomromseparerte verdien i `scp` inneholder akkurat dette scopet.
 *
 * @param scope Ett scope uten blanktegn, for eksempel `reports.read`.
 * @return `true` ved eksakt treff for et token som oppfyller kravene, ellers `false`.
 * @throws IllegalArgumentException hvis [scope] er tom eller inneholder blanktegn.
 * @see hasAppRole
 */
fun JWTPrincipal.hasDelegatedScope(scope: String): Boolean {
    require(scope.isNotBlank() && scope.none { it.isWhitespace() }) { "Expected one delegated scope" }
    if (!canRepresentUser()) return false
    return payload
        .getClaim("scp")
        .asString()
        ?.split(' ')
        ?.contains(scope) == true
}

private fun JWTPrincipal.canRepresentUser(): Boolean {
    val identityType = payload.getClaim("idtyp")
    return identityType.isMissing || identityType.asString()?.let { it.isNotBlank() && it != "app" } == true
}

private fun JWTPrincipal.userNavIdentOrNull(): String? = if (canRepresentUser()) payload.getClaim("NAVident").asString()?.takeIf { it.isNotBlank() } else null

private fun JWTPrincipal.stringListClaim(name: String): List<String> {
    val values =
        try {
            payload.getClaim(name).asList(Any::class.java)
        } catch (_: JWTDecodeException) {
            return emptyList()
        }
    if (values == null) return emptyList()
    val strings = values.filterIsInstance<String>()
    return if (strings.size == values.size && strings.none { it.isBlank() }) strings else emptyList()
}
