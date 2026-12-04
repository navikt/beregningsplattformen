package libs.beregningsflyt

import java.io.File
import java.nio.file.Files

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain

class ScenariolasterTest :
    FunSpec({
        val kataloger = mutableListOf<File>()
        val syntetiskPersonident = "27819697588"

        fun scenario(
            personident: String? = syntetiskPersonident,
            oppdragIdent: String = syntetiskPersonident,
        ): File {
            val katalog = Files.createTempDirectory("beregningsflyt-scenario-").toFile()
            kataloger.add(katalog)
            val skattekort =
                personident?.let {
                    """{"personident":"$it","inntektsaar":2026,"kilde":"test","identifikator":null,"utstedtDato":null}"""
                } ?: "null"
            File(katalog, "skatteKontekst.json").writeText("""{"skattekort":$skattekort,"allokeringer":{}}""")
            File(katalog, "oppdrag.json").writeText("""[{"oppdragGjelderId":"$oppdragIdent"}]""")
            File(katalog, "kontekst.json").writeText(
                """{"gjelder":1,"periode":{"fom":"2026-01-01","tom":"2026-01-31"},"beregnet":"2026-01-01T10:00:00","overfoeringsdato":"2026-01-01"}""",
            )
            File(katalog, "trekk.json").writeText("[]")
            File(katalog, "resultat.json").writeText("{}")
            return katalog
        }

        afterSpec {
            kataloger.forEach { it.deleteRecursively() }
        }

        test("skal lese scenario med syntetisk personident") {
            val katalog = scenario()

            Scenariolaster.last(katalog.path).skatteKontekst shouldBe File(katalog, "skatteKontekst.json").readText()
        }

        test("skal avvise personident uten syntetisk maaned ved innlesing") {
            val katalog = scenario(personident = "00000000000")

            val feil =
                shouldThrow<IllegalArgumentException> {
                    Scenariolaster.last(katalog.path)
                }

            feil.message shouldContain "syntetisk"
            feil.message shouldContain katalog.path
        }

        test("skal avvise skattekort som gjelder en annen person enn oppdraget") {
            val katalog = scenario(oppdragIdent = "03909998637")

            val feil =
                shouldThrow<IllegalArgumentException> {
                    Scenariolaster.last(katalog.path)
                }

            feil.message shouldContain "oppdrag"
            feil.message shouldContain katalog.path
        }

        test("skal tillate scenario uten skattekort") {
            val katalog = scenario(personident = null)

            Scenariolaster.last(katalog.path).skatteKontekst shouldBe """{"skattekort":null,"allokeringer":{}}"""
        }
    })
