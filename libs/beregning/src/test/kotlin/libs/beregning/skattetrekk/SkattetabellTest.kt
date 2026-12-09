package libs.beregning.skattetrekk

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import no.skatteetaten.fastsetting.formueinntekt.forskudd.trekkrutine2026.Periode

class SkattetabellTest :
    FunSpec({
        // Se https://confluence.adeo.no/display/TOB/TOB-3872+-+Behovsbeskrivelse
        test("Riktig tabelltype basert på antall skattedager") {
            SkatteTabell.periodeForTrekktabell(1).periode shouldBe Periode.PERIODE_1_DAG
            SkatteTabell.periodeForTrekktabell(2).periode shouldBe Periode.PERIODE_2_DAGER
            SkatteTabell.periodeForTrekktabell(3).periode shouldBe Periode.PERIODE_3_DAGER
            SkatteTabell.periodeForTrekktabell(4).periode shouldBe Periode.PERIODE_4_DAGER
            (5 until 10).forEach { i -> SkatteTabell.periodeForTrekktabell(i).periode shouldBe Periode.PERIODE_1_UKE }
            (11 until 14).forEach { i -> SkatteTabell.periodeForTrekktabell(i).periode shouldBe Periode.PERIODE_14_DAGER }
            SkatteTabell.periodeForTrekktabell(15) shouldBe PeriodeForTrekktabell.PERIODE_HALV_MAANED_C
            (16 until 18).forEach { i -> SkatteTabell.periodeForTrekktabell(i).periode shouldBe Periode.PERIODE_14_DAGER }
            (18 until 24).forEach { i -> SkatteTabell.periodeForTrekktabell(i).periode shouldBe Periode.PERIODE_1_UKE }

            (25 until 28).forEach { i -> SkatteTabell.periodeForTrekktabell(i).periode shouldBe Periode.PERIODE_1_MAANED }
            SkatteTabell.periodeForTrekktabell(28) shouldBe PeriodeForTrekktabell.PERIODE_4_UKER_E
            (29 until 33).forEach { i -> SkatteTabell.periodeForTrekktabell(i).periode shouldBe Periode.PERIODE_1_MAANED }
            (34 until 54).forEach { i -> SkatteTabell.periodeForTrekktabell(i).periode shouldBe Periode.PERIODE_1_UKE }
            (158..174).forEach { SkatteTabell.periodeForTrekktabell(it).periode shouldBe Periode.PERIODE_1_UKE }
            (175..187).forEach { SkatteTabell.periodeForTrekktabell(it).periode shouldBe Periode.PERIODE_1_MAANED }
            (188..204).forEach { SkatteTabell.periodeForTrekktabell(it).periode shouldBe Periode.PERIODE_1_UKE }

            (2 until 6).forEach { helMnd ->
                (0..7).forEach { dager -> SkatteTabell.periodeForTrekktabell(helMnd * 30 + dager).periode shouldBe Periode.PERIODE_1_MAANED }
                (8..24).forEach { dager -> SkatteTabell.periodeForTrekktabell(helMnd * 30 + dager).periode shouldBe Periode.PERIODE_1_UKE }
                (25..29).forEach { dager -> SkatteTabell.periodeForTrekktabell(helMnd * 30 + dager).periode shouldBe Periode.PERIODE_1_MAANED }
            }
        }

        listOf(2025, 2026).forEach { aar ->
            test("skal ha alle skattetabellperioder for $aar") {
                val periodeklasse = Class.forName("no.skatteetaten.fastsetting.formueinntekt.forskudd.trekkrutine$aar.Periode")

                PeriodeForTrekktabell.entries.forEach { periodeForTrekktabell ->
                    val periode = periodeklasse.getMethod("valueOf", String::class.java).invoke(null, periodeForTrekktabell.periode.name)
                    periode.javaClass shouldBe periodeklasse
                }
            }
        }
    })
