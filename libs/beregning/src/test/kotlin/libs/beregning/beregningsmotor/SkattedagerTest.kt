package libs.beregning.beregningsmotor

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import libs.beregning.beregningsmotor.Dagsum.KalenderBeregnetDagsum
import libs.beregning.beregningsmotor.Dagsum.VerdiBeregnetDagsum
import libs.beregning.skatt.SkattTabellDagerPeriode
import libs.tid.februar
import libs.tid.januar
import libs.tid.mars
import libs.tid.til

class SkattedagerTest :
    FunSpec({
        val januar = 1.januar til 31.januar

        test("Kalenderberegnet ytelse teller dager vanlig") {
            val kalenderBeregnetDagsum = KalenderBeregnetDagsum(januar)
            Dagsum.beregnTabellkortDager(listOf(kalenderBeregnetDagsum)) shouldBe 31
        }

        test("Kalenderberegnede ytelser med overlapp, teller ikke overlappende dager") {
            val kalenderBeregnetDagsum1 = KalenderBeregnetDagsum(januar)
            val kalenderBeregnetDagsum2 = KalenderBeregnetDagsum(15.januar til 15.februar)
            val total = 1.januar til 15.februar
            Dagsum.beregnTabellkortDager(listOf(kalenderBeregnetDagsum1, kalenderBeregnetDagsum2)) shouldBe total.dager()
        }

        test("Verdiberegnet ytelse under 5 dager blir ikke økt med 40 prosent") {
            val meldekortsperiode = 2.mars(2026) til 15.mars(2026)
            meldekortsperiode.ukedager() shouldBe 10
            val verdiBeregnetDagsum = VerdiBeregnetDagsum(meldekortsperiode, 100, 223)
            val riktigSvar = Math.round((((100 * 10) / 223.0))).toInt()
            riktigSvar shouldBe 4
            Dagsum.beregnTabellkortDager(listOf(verdiBeregnetDagsum)) shouldBe riktigSvar
        }

        test("Verdiberegnet ytelse over 5 dager blir økt med 40 prosent") {
            val meldekortsperiode = 2.mars(2026) til 15.mars(2026)
            meldekortsperiode.ukedager() shouldBe 10
            val riktigSvar = Math.round((((100 * 10) / 200) * 1.4)).toInt()
            riktigSvar shouldBe 7

            val verdiBeregnetDagsum = VerdiBeregnetDagsum(meldekortsperiode, 100, 200)
            Dagsum.beregnTabellkortDager(listOf(verdiBeregnetDagsum)) shouldBe riktigSvar
        }

        test("Verdiberegnet ytelse overstyrer kalenderberegnet ytelse") {
            // I dette eksempelet deler den verdiberegnede perioden den kalenderberegnede i midten
            val dagsummer =
                listOf(
                    KalenderBeregnetDagsum(januar),
                    VerdiBeregnetDagsum(8.januar til 22.januar, 100, 200),
                )

            val riktigSvar = (1.januar til 7.januar).dager() + (23.januar til 31.januar).dager() + Math.round(((100 * (8.januar til 22.januar).ukedager()) / 200.0) * 1.4)
            riktigSvar shouldBe 24
            Dagsum.beregnTabellkortDager(dagsummer) shouldBe riktigSvar
        }

        test("Overlappende verdiberegnede ytelser summeres bare innenfor overlappet") {
            val dagsummer =
                listOf(
                    VerdiBeregnetDagsum(januar, 100, 200),
                    VerdiBeregnetDagsum(8.januar til 22.januar, 300, 400),
                )

            val dagerFørOverlapp = (100 * (1.januar til 7.januar).ukedager()) / 200.0
            val dagerIOverlapp = (400 * (8.januar til 22.januar).ukedager()) / 600.0
            val dagerEtterOverlapp = (100 * (23.januar til 31.januar).ukedager()) / 200.0

            println("$dagerFørOverlapp $dagerIOverlapp $dagerEtterOverlapp ")

            val riktigSvar = Math.round((dagerFørOverlapp + dagerIOverlapp + dagerEtterOverlapp) * 1.4).toInt()
            riktigSvar shouldBe 19
            Dagsum.beregnTabellkortDager(dagsummer) shouldBe riktigSvar
        }

        test("Verdiberegnet ytelse overstyrer kalenderberegnet ytelse med samme sluttdato") {
            val dagsummer =
                listOf(
                    VerdiBeregnetDagsum(1.januar til 10.januar, 100, 200),
                    KalenderBeregnetDagsum(5.januar til 10.januar),
                )

            val riktigSvar = Math.round((100 * (1.januar til 10.januar).ukedager()) / 200.0).toInt()
            riktigSvar shouldBe 4
            Dagsum.beregnTabellkortDager(dagsummer) shouldBe riktigSvar
        }

        test("Lengre kalenderberegnet ytelse beholder halen når verdiberegnet ytelse har samme startdato") {
            val dagsummer =
                listOf(
                    KalenderBeregnetDagsum(januar),
                    VerdiBeregnetDagsum(1.januar til 10.januar, 100, 200),
                )

            val verdiberegnedeDager = Math.round((100 * (1.januar til 10.januar).ukedager()) / 200.0).toInt()
            val riktigSvar = verdiberegnedeDager + (11.januar til 31.januar).dager()
            riktigSvar shouldBe 25
            Dagsum.beregnTabellkortDager(dagsummer) shouldBe riktigSvar
        }

        test("Lengre kalenderberegnet ytelse beholder halen når verdiberegnet ytelse kommer først med samme startdato") {
            val dagsummer =
                listOf(
                    VerdiBeregnetDagsum(1.januar til 10.januar, 100, 200),
                    KalenderBeregnetDagsum(januar),
                )

            val verdiberegnedeDager = Math.round((100 * (1.januar til 10.januar).ukedager()) / 200.0).toInt()
            val riktigSvar = verdiberegnedeDager + (11.januar til 31.januar).dager()
            riktigSvar shouldBe 25
            Dagsum.beregnTabellkortDager(dagsummer) shouldBe riktigSvar
        }

        test("Lengre verdiberegnet ytelse overstyrer kalenderberegnet ytelse med samme startdato") {
            val dagsummer =
                listOf(
                    KalenderBeregnetDagsum(1.januar til 10.januar),
                    VerdiBeregnetDagsum(1.januar til 20.januar, 100, 200),
                )

            val riktigSvar = Math.round(((100 * (1.januar til 20.januar).ukedager()) / 200.0) * 1.4).toInt()
            riktigSvar shouldBe 11
            Dagsum.beregnTabellkortDager(dagsummer) shouldBe riktigSvar
        }

        test("Lengre verdiberegnet ytelse overstyrer kalenderberegnet ytelse når den kommer først med samme startdato") {
            val dagsummer =
                listOf(
                    VerdiBeregnetDagsum(1.januar til 20.januar, 100, 200),
                    KalenderBeregnetDagsum(1.januar til 10.januar),
                )

            val riktigSvar = Math.round(((100 * (1.januar til 20.januar).ukedager()) / 200.0) * 1.4).toInt()
            riktigSvar shouldBe 11
            Dagsum.beregnTabellkortDager(dagsummer) shouldBe riktigSvar
        }

        test("Verdiberegnede ytelser med samme startdato summerer bare satsene i overlappet når lengste periode kommer først") {
            val dagsummer =
                listOf(
                    VerdiBeregnetDagsum(januar, 100, 200),
                    VerdiBeregnetDagsum(1.januar til 10.januar, 300, 400),
                )

            val dagerIOverlapp = (400 * (1.januar til 10.januar).ukedager()) / 600.0
            val dagerEtterOverlapp = (100 * (11.januar til 31.januar).ukedager()) / 200.0
            val riktigSvar = Math.round((dagerIOverlapp + dagerEtterOverlapp) * 1.4).toInt()
            riktigSvar shouldBe 18
            Dagsum.beregnTabellkortDager(dagsummer) shouldBe riktigSvar
        }

        test("Verdiberegnede ytelser med samme startdato summerer bare satsene i overlappet når korteste periode kommer først") {
            val dagsummer =
                listOf(
                    VerdiBeregnetDagsum(1.januar til 10.januar, 300, 400),
                    VerdiBeregnetDagsum(januar, 100, 200),
                )

            val dagerIOverlapp = (400 * (1.januar til 10.januar).ukedager()) / 600.0
            val dagerEtterOverlapp = (100 * (11.januar til 31.januar).ukedager()) / 200.0
            val riktigSvar = Math.round((dagerIOverlapp + dagerEtterOverlapp) * 1.4).toInt()
            riktigSvar shouldBe 18
            Dagsum.beregnTabellkortDager(dagsummer) shouldBe riktigSvar
        }

        test("Verdiberegnede ytelser med samme sluttdato teller prefikset én gang og summerer satsene i overlappet") {
            val dagsummer =
                listOf(
                    VerdiBeregnetDagsum(januar, 100, 200),
                    VerdiBeregnetDagsum(8.januar til 31.januar, 300, 300),
                )

            val dagerFørOverlapp = (100 * (1.januar til 7.januar).ukedager()) / 200.0
            val dagerIOverlapp = (400 * (8.januar til 31.januar).ukedager()) / 500.0
            val riktigSvar = Math.round((dagerFørOverlapp + dagerIOverlapp) * 1.4).toInt()
            riktigSvar shouldBe 24
            Dagsum.beregnTabellkortDager(dagsummer) shouldBe riktigSvar
        }

        test("Verdiberegnet ytelse med 7,5 dager rundes opp til 11 etter økning med 40 prosent") {
            val periode = 1.januar til 19.januar
            periode.ukedager() shouldBe 15
            val dagsummer = listOf(VerdiBeregnetDagsum(periode, 100, 200))

            val riktigSvar = Math.round(((100 * periode.ukedager()) / 200.0) * 1.4).toInt()
            riktigSvar shouldBe 11
            Dagsum.beregnTabellkortDager(dagsummer) shouldBe riktigSvar
        }

        test("Verdiberegnet ytelse med 12,5 dager rundes opp til 18 etter økning med 40 prosent") {
            val periode = 1.januar til 2.februar
            periode.ukedager() shouldBe 25
            val dagsummer = listOf(VerdiBeregnetDagsum(periode, 100, 200))

            val riktigSvar = Math.round(((100 * periode.ukedager()) / 200.0) * 1.4).toInt()
            riktigSvar shouldBe 18
            Dagsum.beregnTabellkortDager(dagsummer) shouldBe riktigSvar
        }

        test("Ekstrainfo viser samme skattedager som beregningen for verdiberegnet ytelse under 5 dager") {
            val periode = 1.januar til 3.januar
            val dagsummer = listOf(VerdiBeregnetDagsum(periode, 100, 100))
            val perioder =
                listOf(
                    SkattTabellDagerPeriode(
                        bruttoYtelse = (100 * periode.ukedager()).toBigDecimal(),
                        vedtakssats = 100.toBigDecimal(),
                        antallKalenderdager = periode.dager(),
                        antallArbeidsdager = periode.ukedager(),
                    ),
                )

            val riktigSvar = Math.round((100 * periode.ukedager()) / 100.0).toInt()
            riktigSvar shouldBe 3
            Dagsum.beregnTabellkortDager(dagsummer) shouldBe riktigSvar
            perioder
                .tilVerdiberegnetPartiInfo()
                .verdier
                .getValue("skattedager")
                .verdi shouldBe riktigSvar.toString()
        }

        test("Ekstrainfo runder skattedager opp på samme måte som beregningen etter økning med 40 prosent") {
            val periode = 1.januar til 19.januar
            val dagsummer = listOf(VerdiBeregnetDagsum(periode, 100, 200))
            val perioder =
                listOf(
                    SkattTabellDagerPeriode(
                        bruttoYtelse = (100 * periode.ukedager()).toBigDecimal(),
                        vedtakssats = 200.toBigDecimal(),
                        antallKalenderdager = periode.dager(),
                        antallArbeidsdager = periode.ukedager(),
                    ),
                )

            val riktigSvar = Math.round(((100 * periode.ukedager()) / 200.0) * 1.4).toInt()
            riktigSvar shouldBe 11
            Dagsum.beregnTabellkortDager(dagsummer) shouldBe riktigSvar
            perioder
                .tilVerdiberegnetPartiInfo()
                .verdier
                .getValue("skattedager")
                .verdi shouldBe riktigSvar.toString()
        }
    })
