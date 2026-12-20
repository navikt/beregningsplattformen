package libs.domene.skattekort

import java.time.LocalDateTime

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

class SkattekortTest :
    FunSpec({
        val json = Json { encodeDefaults = true }
        val personidentJson =
            """{"personident":"01010112345","inntektsaar":2026,"kilde":"SKE","identifikator":1,"utstedtDato":"2026-01-01"}"""

        test("ID-typene skal ikke implementere felles grensesnitt") {
            SkattekortId::class.java.interfaces.toList() shouldBe emptyList()
            ForskuddstrekkId::class.java.interfaces.toList() shouldBe emptyList()
        }

        test("ID-typene skal serialiseres som tall") {
            json.encodeToString(SkattekortId(42)) shouldBe "42"
            json.encodeToString(ForskuddstrekkId(43)) shouldBe "43"
            json.decodeFromString<SkattekortId>("42") shouldBe SkattekortId(42)
            json.decodeFromString<ForskuddstrekkId>("43") shouldBe ForskuddstrekkId(43)
        }

        test("skal validere personident ved kopiering") {
            val skattekort = json.decodeFromString<Skattekort>(personidentJson)

            shouldThrow<IllegalArgumentException> {
                skattekort.copy(personident = "")
            }
        }

        test("skal kreve personident i serialiserte skattekort") {
            shouldThrow<SerializationException> {
                json.decodeFromString<Skattekort>(personidentJson.replace(""""personident":"01010112345",""", ""))
            }
            shouldThrow<SerializationException> {
                json.decodeFromString<Skattekort>(personidentJson.replace(""""01010112345"""", "null"))
            }
        }

        test("skal avvise ugyldig personident") {
            listOf("", "0101011234", "010101123456", "0101011234A").forEach { personident ->
                shouldThrow<IllegalArgumentException> {
                    json.decodeFromString<Skattekort>(
                        personidentJson.replace("01010112345", personident),
                    )
                }
            }
        }

        test("skal bevare skattekortets gyldighetsperiode") {
            val skattekort = json.decodeFromString<Skattekort>(personidentJson)

            listOf("2026-01-01T00:00", "2026-12-31T23:59", "2027-01-31T23:59").forEach {
                skattekort.erGyldigForBeregningsDato(LocalDateTime.parse(it)) shouldBe skattekort
            }
            listOf("2025-12-31T23:59", "2027-02-01T00:00", "2028-01-01T00:00").forEach {
                skattekort.erGyldigForBeregningsDato(LocalDateTime.parse(it)) shouldBe null
            }
        }

        test("skal bevare tilleggsopplysninger og oppslag av koder") {
            val skattekort =
                json.decodeFromString<Skattekort>(personidentJson).copy(
                    tilleggsopplysning =
                        setOf(
                            Tilleggsopplysning.OPPHOLD_PAA_SVALBARD,
                            Tilleggsopplysning.OPPHOLD_I_TILTAKSSONE,
                        ),
                )

            skattekort.svalbard() shouldBe true
            skattekort.tiltakssone() shouldBe true
        }
    })
