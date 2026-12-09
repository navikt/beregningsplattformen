package libs.authorization

/**
 * Angir at et autentisert kall ikke oppfyller tilgangskravene.
 *
 * [requireAccess] kaster dette unntaket når hele tilgangsregelen gir avslag.
 * Appens feilhåndterer kan oversette det til `403 Forbidden`.
 */
class AuthorizationException : RuntimeException("Access denied")
