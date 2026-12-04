package libs.beregning.integrasjon

import java.io.File
import java.nio.file.Files

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain

class SkatteKontekstFileRepositoryTest :
    FunSpec({
        val kataloger = mutableListOf<File>()
        val syntetiskPersonident = "27819697588"

        fun scenario(
            personident: String? = syntetiskPersonident,
            oppdragIdent: String = syntetiskPersonident,
        ): File {
            val katalog = Files.createTempDirectory("skattekort-scenario-").toFile()
            kataloger.add(katalog)
            val skattekort =
                personident?.let {
                    """{"personident":"$it","inntektsaar":2026,"kilde":"test","identifikator":null,"utstedtDato":null}"""
                } ?: "null"
            File(katalog, "skatteKontekst.json").writeText("""{"skattekort":$skattekort,"allokeringer":{}}""")
            File(katalog, "oppdrag.json").writeText(
                """[{"kodeAksjon":"1","kodeEndring":"NY","kodeFagomraade":"AAP","oppdragGjelderId":"$oppdragIdent","datoOppdragGjelderFom":"2026-01-01","saksbehId":"test"}]""",
            )
            return katalog
        }

        afterSpec {
            kataloger.forEach { it.deleteRecursively() }
        }

        test("skal lese skattekort med syntetisk personident") {
            val katalog = scenario()

            SkatteKontekstFileRepository.les(katalog, "skatteKontekst.json").skattekort?.personident shouldBe syntetiskPersonident
        }

        test("skal avvise personident uten syntetisk maaned ved innlesing") {
            val katalog = scenario(personident = "00000000000")

            val feil =
                shouldThrow<IllegalArgumentException> {
                    SkatteKontekstFileRepository.les(katalog, "skatteKontekst.json")
                }

            feil.message shouldContain "syntetisk"
            feil.message shouldContain File(katalog, "skatteKontekst.json").path
        }

        test("skal avvise skattekort som gjelder en annen person enn oppdraget") {
            val katalog = scenario(oppdragIdent = "03909998637")

            val feil =
                shouldThrow<IllegalArgumentException> {
                    SkatteKontekstFileRepository.les(katalog, "skatteKontekst.json")
                }

            feil.message shouldContain "oppdrag"
            feil.message shouldContain File(katalog, "skatteKontekst.json").path
        }

        test("skal tillate scenario uten skattekort") {
            val katalog = scenario(personident = null)

            SkatteKontekstFileRepository.les(katalog, "skatteKontekst.json").skattekort shouldBe null
        }
    })
