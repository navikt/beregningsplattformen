package apps.beregningsplattform.oppdragsmottak.intern

import java.time.LocalDate
import java.time.Year
import java.util.UUID

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import libs.domene.identifikator.Personidentifikator
import libs.oppdrag.Oppdrag
import libs.oppdrag.Opplysninger
import libs.tid.DefaultTidslinjesamling
import libs.tid.Periode
import libs.tid.Tidslinje
import libs.tid.til

class SkattekortbehovTest :
    FunSpec({
        val xml = checkNotNull(javaClass.getResource("/NyttOppdragDP.xml")).readText()
        val oppdrag = Oppdrag.fraXml(xml).shouldBeInstanceOf<Oppdrag.Utbetaling>()
        val opplysninger =
            oppdrag.oppdragstidslinje
                .first()
                .second.values
                .first()
        val gjelder = checkNotNull(opplysninger.gjelder)
        val fnr = gjelder.opplysning.shouldBeInstanceOf<Personidentifikator>()
        val annetFnr = Personidentifikator("00000000001")
        val innevaerendeAar = Year.of(2026)

        fun tidslinje(vararg segmenter: Pair<Periode, Opplysninger>) =
            DefaultTidslinjesamling(
                segmenter
                    .mapIndexed { indeks, (periode, verdi) ->
                        UUID(0L, indeks.toLong()) to Tidslinje.Builder<Opplysninger>().periode(periode, verdi).build()
                    }.toMap(),
            )

        test("bruker begge endepunkter og fjerner like person- og årskombinasjoner") {
            val samling =
                tidslinje(
                    (LocalDate.of(2024, 12, 31) til LocalDate.of(2025, 1, 1)) to opplysninger,
                    (LocalDate.of(2025, 1, 1) til LocalDate.of(2025, 2, 1)) to opplysninger,
                    (LocalDate.of(2027, 1, 1) til LocalDate.of(2027, 2, 1)) to opplysninger,
                )
            finnSkattekortbehov(samling, innevaerendeAar) shouldBe
                setOf(fnr to Year.of(2024), fnr to Year.of(2025), fnr to Year.of(2027))
        }

        test("avgrenser åpen periode til inneværende år") {
            val samling = tidslinje(Periode.ÅpenPeriode(LocalDate.of(2024, 12, 1)) to opplysninger)
            finnSkattekortbehov(samling, innevaerendeAar) shouldBe
                setOf(fnr to Year.of(2024), fnr to Year.of(2025), fnr to Year.of(2026))
        }

        test("bestiller for personen oppdraget gjelder, ikke for mottakeren") {
            val dag = LocalDate.of(2026, 1, 1)
            val samling =
                tidslinje(
                    (dag til dag) to opplysninger,
                    (dag til dag) to
                        opplysninger.copy(
                            gjelder = gjelder.copy(opplysning = annetFnr),
                            utbetalesTil = checkNotNull(opplysninger.utbetalesTil).copy(opplysning = fnr),
                        ),
                )
            finnSkattekortbehov(samling, innevaerendeAar) shouldBe setOf(fnr to innevaerendeAar, annetFnr to innevaerendeAar)
        }

        test("gir ingen bestillinger for tom tidslinje") {
            finnSkattekortbehov(tidslinje(), innevaerendeAar) shouldBe emptySet()
        }

        test("avviser segment uten personidentifikator") {
            val dag = LocalDate.of(2026, 1, 1)
            val samling = tidslinje((dag til dag) to opplysninger.copy(gjelder = null))
            shouldThrow<IllegalStateException> { finnSkattekortbehov(samling, innevaerendeAar) }
        }
    })
