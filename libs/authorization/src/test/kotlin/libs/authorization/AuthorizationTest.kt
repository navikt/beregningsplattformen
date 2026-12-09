package libs.authorization

import com.auth0.jwt.JWT
import com.auth0.jwt.algorithms.Algorithm
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.ktor.server.auth.jwt.JWTPrincipal

internal class AuthorizationTest :
    FunSpec({
        test("henter NAV-ident og unike gruppe-ID-er fra brukertoken") {
            val user =
                checkNotNull(
                    principal(
                        "NAVident" to "Z999999",
                        "groups" to listOf("group-read", "group-write", "group-read"),
                    ).entraUserOrNull(),
                )

            user.navIdent shouldBe "Z999999"
            user.groupIds shouldBe setOf("group-read", "group-write")
        }

        test("gir ingen brukerkontekst for apptoken eller uten gyldig NAV-ident") {
            principal("idtyp" to "app", "NAVident" to "Z999999").entraUserOrNull() shouldBe null
            principal("idtyp" to 123, "NAVident" to "Z999999").entraUserOrNull() shouldBe null
            principal("scp" to "reports.read").entraUserOrNull() shouldBe null
            principal("NAVident" to " ").entraUserOrNull() shouldBe null
        }

        test("gir ingen gruppemedlemskap når gruppelisten mangler eller er feilformet") {
            val withoutGroups = checkNotNull(principal("NAVident" to "Z999999").entraUserOrNull())
            val withMalformedGroups =
                checkNotNull(principal("NAVident" to "Z999999", "groups" to listOf("group-read", 123)).entraUserOrNull())

            withoutGroups.groupIds shouldBe emptySet<String>()
            withMalformedGroups.groupIds shouldBe emptySet<String>()
        }

        test("kaster bare når hele tilgangsregelen gir avslag") {
            val user = principal("scp" to "reports.read")

            user.requireAccess { hasAppRole("read") || hasDelegatedScope("reports.read") }
            shouldThrow<AuthorizationException> {
                user.requireAccess { hasAppRole("read") || hasDelegatedScope("reports.write") }
            }
        }

        test("tillater bare eksakt rolle i et apptoken") {
            val app = principal("idtyp" to "app", "roles" to listOf("read", "write"))
            val user = principal("NAVident" to "Z999999", "roles" to listOf("read"))

            app.hasAppRole("read") shouldBe true
            app.hasAppRole("rea") shouldBe false
            app.hasAppRole("Read") shouldBe false
            user.hasAppRole("read") shouldBe false
        }

        test("avviser manglende og feilformede roller") {
            principal("idtyp" to "app").hasAppRole("read") shouldBe false
            principal("idtyp" to "app", "roles" to "read").hasAppRole("read") shouldBe false
            principal("idtyp" to "app", "roles" to listOf("read", 123)).hasAppRole("read") shouldBe false
        }

        test("krever eksakt gruppe og NAV-ident for gruppetilgang") {
            val user = principal("NAVident" to "Z999999", "groups" to listOf("group-read"))

            user.hasUserGroup("group-read") shouldBe true
            user.hasUserGroup("group") shouldBe false
            principal("groups" to listOf("group-read")).hasUserGroup("group-read") shouldBe false
            principal("NAVident" to "Z999999", "groups" to "group-read").hasUserGroup("group-read") shouldBe false
        }

        test("ser etter ett eksakt delegert scope i scp") {
            val user = principal("scp" to "defaultaccess reports.read")

            user.hasDelegatedScope("reports.read") shouldBe true
            user.hasDelegatedScope("reports") shouldBe false
            principal().hasDelegatedScope("reports.read") shouldBe false
            principal("scp" to listOf("reports.read")).hasDelegatedScope("reports.read") shouldBe false
        }

        test("avviser apptoken og feilformet tokentype i brukersjekkene") {
            for (type in listOf("app", 123)) {
                val token =
                    principal(
                        "idtyp" to type,
                        "NAVident" to "Z999999",
                        "groups" to listOf("group-read"),
                        "scp" to "reports.read",
                    )

                token.hasUserGroup("group-read") shouldBe false
                token.hasDelegatedScope("reports.read") shouldBe false
            }
        }

        test("avviser tomme krav og flere scopes i samme sjekk") {
            val token = principal()

            shouldThrow<IllegalArgumentException> { token.hasAppRole(" ") }
            shouldThrow<IllegalArgumentException> { token.hasUserGroup("") }
            shouldThrow<IllegalArgumentException> { token.hasDelegatedScope("read write") }
        }
    })

private fun principal(vararg claims: Pair<String, Any>): JWTPrincipal {
    val algorithm = Algorithm.HMAC256("synthetic-test-key")
    val token = JWT.create().withPayload(claims.toMap()).sign(algorithm)
    return JWTPrincipal(JWT.require(algorithm).build().verify(token))
}
