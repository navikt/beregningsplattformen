package no.nav.utbetaling.beregning.skattekort.intern

import java.math.BigDecimal
import java.time.LocalDate

import domene.skattekort.ForskuddstrekkKode
import domene.skattekort.ForskuddstrekkType
import domene.skattekort.Tilleggsopplysning
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

class SkattekortMapperTest :
    FunSpec({
        val respons =
            SkattekortBestillingResponse(
                fnr = "01010112345",
                inntektsaar = 2026,
                kilde = "SKE",
                identifikator = 42,
                utstedtDato = LocalDate.of(2026, 1, 1),
                resultatForSkattekort = null,
                tillegsopplysningList = listOf("oppholdPaaSvalbard"),
                forskuddstrekkList =
                    listOf(
                        ForskuddstrekkResponse(
                            trekkode = "loennFraNAV",
                            trekktabell = TabellkortResponse("8000", BigDecimal("25.75"), BigDecimal("10.5")),
                        ),
                        ForskuddstrekkResponse(
                            trekkode = "pensjonFraNAV",
                            prosentkort = ProsentkortResponse(BigDecimal("30.50")),
                        ),
                        ForskuddstrekkResponse(
                            trekkode = "ufoeretrygdFraNAV",
                            frikort = FrikortResponse(100000),
                        ),
                    ),
            )

        test("skal konvertere responsen til den felles domenemodellen med personident") {
            val skattekort = respons.toSkattekort()

            skattekort.personident shouldBe respons.fnr
            skattekort.id shouldBe null
            skattekort.inntektsaar shouldBe respons.inntektsaar
            skattekort.kilde shouldBe respons.kilde
            skattekort.identifikator shouldBe respons.identifikator
            skattekort.utstedtDato shouldBe respons.utstedtDato
            skattekort.tilleggsopplysning shouldBe setOf(Tilleggsopplysning.OPPHOLD_PAA_SVALBARD)
            skattekort.forskuddsTrekk.map { it.typeForskuddsTrekk } shouldBe
                listOf(ForskuddstrekkType.TABELLKORT, ForskuddstrekkType.PROSENTKORT, ForskuddstrekkType.FRIKORT)
            skattekort.forskuddsTrekk[0].trekkKode shouldBe ForskuddstrekkKode.LOENN_FRA_NAV
            skattekort.forskuddsTrekk[0].trekktabell shouldBe "8000"
            skattekort.forskuddsTrekk[0].prosentsats shouldBe BigDecimal("25.75")
            skattekort.forskuddsTrekk[0].antallMndForTrekk shouldBe BigDecimal("10.5")
            skattekort.forskuddsTrekk[1].prosentsats shouldBe BigDecimal("30.50")
            skattekort.forskuddsTrekk[2].frikortBelop shouldBe 100000
        }

        test("skal avvise manglende eller tvetydige trekktyper") {
            listOf(
                ForskuddstrekkResponse("loennFraNAV"),
                respons.forskuddstrekkList[0].copy(frikort = FrikortResponse(100)),
            ).forEach { trekk ->
                shouldThrow<IllegalArgumentException> {
                    respons.copy(forskuddstrekkList = listOf(trekk)).toSkattekort()
                }
            }
        }

        test("skal bevare validering av prosentsats, trekkperioder, tabellnummer og frikort") {
            val tabell = respons.forskuddstrekkList[0]
            val tabellkort = requireNotNull(tabell.trekktabell)
            listOf(
                tabell.copy(trekktabell = tabellkort.copy(tabellnummer = "")),
                tabell.copy(trekktabell = tabellkort.copy(prosentSats = BigDecimal("100.01"))),
                tabell.copy(trekktabell = tabellkort.copy(prosentSats = BigDecimal("-0.01"))),
                tabell.copy(trekktabell = tabellkort.copy(prosentSats = BigDecimal("1.001"))),
                tabell.copy(trekktabell = tabellkort.copy(antallMaanederForTrekk = BigDecimal.ZERO)),
                tabell.copy(trekktabell = tabellkort.copy(antallMaanederForTrekk = BigDecimal("12.1"))),
                tabell.copy(trekktabell = tabellkort.copy(antallMaanederForTrekk = BigDecimal("10.55"))),
                respons.forskuddstrekkList[2].copy(frikort = FrikortResponse(-1)),
            ).forEach { trekk ->
                shouldThrow<IllegalArgumentException> {
                    respons.copy(forskuddstrekkList = listOf(trekk)).toSkattekort()
                }
            }
        }
    })
