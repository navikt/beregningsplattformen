package libs.beregning.beregningsmotor

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import libs.beregning.beregningsmotor.Dagsum.BeregnedeDager
import libs.beregning.beregningsmotor.Dagsum.KalenderBeregnetDagsum
import libs.beregning.beregningsmotor.Dagsum.VerdiBeregnetDagsum
import libs.tid.februar
import libs.tid.januar
import libs.tid.mars
import libs.tid.til

class SkattedagerTest :
    FunSpec({
        val januar = 1.januar til 31.januar

        test("BeregnedeDager uten verdiperioder gir bare kalenderdager") {
            BeregnedeDager(listOf(KalenderBeregnetDagsum(1.januar til 3.januar, emptyList())), emptyList()).totalAntallDager() shouldBe 3
        }

        test("BeregnedeDager beholder verdiperiodene og legger til kalenderdagene") {
            val perioder =
                listOf(
                    VerdiBeregnetDagsum(1.januar til 3.januar, 100, 200),
                    VerdiBeregnetDagsum(4.januar til 5.januar, 100, 200),
                )

            val resultat = BeregnedeDager(listOf(KalenderBeregnetDagsum(1.januar til 2.januar, emptyList())), perioder)

            resultat.verdiDagerGrunnlag shouldBe perioder
            resultat.totalAntallDager() shouldBe 5
        }

        test("BeregnedeDager bruker samlet verdigrunnlag ved terskelen på 4,5 dager") {
            val perioder =
                listOf(
                    VerdiBeregnetDagsum(1.januar til 2.januar, 100, 200),
                    VerdiBeregnetDagsum(3.januar til 11.januar, 100, 200),
                )

            BeregnedeDager(emptyList(), perioder).totalAntallDager() shouldBe 6
        }

        test("BeregnedeDager beholder dagens desimalavrunding per verdiperiode") {
            val perioder =
                listOf(
                    VerdiBeregnetDagsum(1.januar til 2.januar, 100, 600),
                    VerdiBeregnetDagsum(3.januar til 4.januar, 100, 600),
                    VerdiBeregnetDagsum(5.januar til 6.februar, 100, 600),
                )

            BeregnedeDager(emptyList(), perioder).totalAntallDager() shouldBe 4
        }

        test("Kalenderberegning teller alle dager i perioden") {
            val kalenderBeregnetDagsum = KalenderBeregnetDagsum(januar, emptyList())
            Dagsum.beregnTabellkortDager(listOf(kalenderBeregnetDagsum)).totalAntallDager() shouldBe 31
        }

        test("Kalenderberegning teller overlappende dager én gang") {
            val kalenderBeregnetDagsum1 = KalenderBeregnetDagsum(januar, emptyList())
            val kalenderBeregnetDagsum2 = KalenderBeregnetDagsum(15.januar til 15.februar, emptyList())
            val total = 1.januar til 15.februar
            Dagsum.beregnTabellkortDager(listOf(kalenderBeregnetDagsum1, kalenderBeregnetDagsum2)).totalAntallDager() shouldBe total.dager()
        }

        test("Verdiberegning gir ikke 40 prosent påslag under 4,5 dager") {
            val meldekortsperiode = 2.mars(2026) til 15.mars(2026)
            meldekortsperiode.ukedager() shouldBe 10
            val verdiBeregnetDagsum = VerdiBeregnetDagsum(meldekortsperiode, 100, 223)
            val riktigSvar = Math.round((((100 * 10) / 223.0))).toInt()
            riktigSvar shouldBe 4
            Dagsum.beregnTabellkortDager(listOf(verdiBeregnetDagsum)).totalAntallDager() shouldBe riktigSvar
        }

        test("Verdiberegnet ytelse over 5 dager blir økt med 40 prosent") {
            val meldekortsperiode = 2.mars(2026) til 15.mars(2026)
            meldekortsperiode.ukedager() shouldBe 10
            val riktigSvar = Math.round((((100 * 10) / 200) * 1.4)).toInt()
            riktigSvar shouldBe 7

            val verdiBeregnetDagsum = VerdiBeregnetDagsum(meldekortsperiode, 100, 200)
            Dagsum.beregnTabellkortDager(listOf(verdiBeregnetDagsum)).totalAntallDager() shouldBe riktigSvar
        }

        test("Verdiberegning erstatter kalenderberegning i overlappet") {
            val dagsummer =
                listOf(
                    KalenderBeregnetDagsum(januar, emptyList()),
                    VerdiBeregnetDagsum(8.januar til 22.januar, 100, 200),
                )

            val riktigSvar = (1.januar til 7.januar).dager() + (23.januar til 31.januar).dager() + Math.round(((100 * (8.januar til 22.januar).ukedager()) / 200.0) * 1.4)
            riktigSvar shouldBe 24
            Dagsum.beregnTabellkortDager(dagsummer).totalAntallDager() shouldBe riktigSvar
        }

        test("Verdiberegning summerer sats og vedtakssats i overlappet") {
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
            val resultat = Dagsum.beregnTabellkortDager(dagsummer)
            resultat.verdiDagerGrunnlag shouldBe
                listOf(
                    VerdiBeregnetDagsum(1.januar til 7.januar, 100, 200),
                    VerdiBeregnetDagsum(8.januar til 22.januar, 400, 600),
                    VerdiBeregnetDagsum(23.januar til 31.januar, 100, 200),
                )
            resultat.totalAntallDager() shouldBe riktigSvar
        }

        test("En kalenderperiode innenfor verdiperioden gir ingen ekstra dager ved felles sluttdato") {
            val dagsummer =
                listOf(
                    VerdiBeregnetDagsum(1.januar til 10.januar, 100, 200),
                    KalenderBeregnetDagsum(5.januar til 10.januar, emptyList()),
                )

            val riktigSvar = Math.round((100 * (1.januar til 10.januar).ukedager()) / 200.0).toInt()
            riktigSvar shouldBe 4
            Dagsum.beregnTabellkortDager(dagsummer).totalAntallDager() shouldBe riktigSvar
        }

        test("Kalenderdager etter verdiperioden telles med ved felles startdato (kalenderperiode først)") {
            val dagsummer =
                listOf(
                    KalenderBeregnetDagsum(januar, emptyList()),
                    VerdiBeregnetDagsum(1.januar til 10.januar, 100, 200),
                )

            val verdiberegnedeDager = Math.round((100 * (1.januar til 10.januar).ukedager()) / 200.0).toInt()
            val riktigSvar = verdiberegnedeDager + (11.januar til 31.januar).dager()
            riktigSvar shouldBe 25
            Dagsum.beregnTabellkortDager(dagsummer).totalAntallDager() shouldBe riktigSvar
        }

        test("Kalenderdager etter verdiperioden telles med ved felles startdato (verdiperiode først)") {
            val dagsummer =
                listOf(
                    VerdiBeregnetDagsum(1.januar til 10.januar, 100, 200),
                    KalenderBeregnetDagsum(januar, emptyList()),
                )

            val verdiberegnedeDager = Math.round((100 * (1.januar til 10.januar).ukedager()) / 200.0).toInt()
            val riktigSvar = verdiberegnedeDager + (11.januar til 31.januar).dager()
            riktigSvar shouldBe 25
            Dagsum.beregnTabellkortDager(dagsummer).totalAntallDager() shouldBe riktigSvar
        }

        test("En kalenderperiode innenfor verdiperioden gir ingen ekstra dager ved felles startdato (kalenderperiode først)") {
            val dagsummer =
                listOf(
                    KalenderBeregnetDagsum(1.januar til 10.januar, emptyList()),
                    VerdiBeregnetDagsum(1.januar til 20.januar, 100, 200),
                )

            val riktigSvar = Math.round(((100 * (1.januar til 20.januar).ukedager()) / 200.0) * 1.4).toInt()
            riktigSvar shouldBe 11
            Dagsum.beregnTabellkortDager(dagsummer).totalAntallDager() shouldBe riktigSvar
        }

        test("En kalenderperiode innenfor verdiperioden gir ingen ekstra dager ved felles startdato (verdiperiode først)") {
            val dagsummer =
                listOf(
                    VerdiBeregnetDagsum(1.januar til 20.januar, 100, 200),
                    KalenderBeregnetDagsum(1.januar til 10.januar, emptyList()),
                )

            val riktigSvar = Math.round(((100 * (1.januar til 20.januar).ukedager()) / 200.0) * 1.4).toInt()
            riktigSvar shouldBe 11
            Dagsum.beregnTabellkortDager(dagsummer).totalAntallDager() shouldBe riktigSvar
        }

        test("Satsene summeres bare i overlappet (felles startdato, lengste verdiperiode først)") {
            val dagsummer =
                listOf(
                    VerdiBeregnetDagsum(januar, 100, 200),
                    VerdiBeregnetDagsum(1.januar til 10.januar, 300, 400),
                )

            val dagerIOverlapp = (400 * (1.januar til 10.januar).ukedager()) / 600.0
            val dagerEtterOverlapp = (100 * (11.januar til 31.januar).ukedager()) / 200.0
            val riktigSvar = Math.round((dagerIOverlapp + dagerEtterOverlapp) * 1.4).toInt()
            riktigSvar shouldBe 18
            Dagsum.beregnTabellkortDager(dagsummer).totalAntallDager() shouldBe riktigSvar
        }

        test("Satsene summeres bare i overlappet (felles startdato, korteste verdiperiode først)") {
            val dagsummer =
                listOf(
                    VerdiBeregnetDagsum(1.januar til 10.januar, 300, 400),
                    VerdiBeregnetDagsum(januar, 100, 200),
                )

            val dagerIOverlapp = (400 * (1.januar til 10.januar).ukedager()) / 600.0
            val dagerEtterOverlapp = (100 * (11.januar til 31.januar).ukedager()) / 200.0
            val riktigSvar = Math.round((dagerIOverlapp + dagerEtterOverlapp) * 1.4).toInt()
            riktigSvar shouldBe 18
            Dagsum.beregnTabellkortDager(dagsummer).totalAntallDager() shouldBe riktigSvar
        }

        test("Satsene summeres bare i overlappet ved felles sluttdato") {
            val dagsummer =
                listOf(
                    VerdiBeregnetDagsum(januar, 100, 200),
                    VerdiBeregnetDagsum(8.januar til 31.januar, 300, 300),
                )

            val dagerFørOverlapp = (100 * (1.januar til 7.januar).ukedager()) / 200.0
            val dagerIOverlapp = (400 * (8.januar til 31.januar).ukedager()) / 500.0
            val riktigSvar = Math.round((dagerFørOverlapp + dagerIOverlapp) * 1.4).toInt()
            riktigSvar shouldBe 24
            Dagsum.beregnTabellkortDager(dagsummer).totalAntallDager() shouldBe riktigSvar
        }

        test("Verdiberegnet ytelse med 7,5 dager rundes opp til 11 etter økning med 40 prosent") {
            val periode = 1.januar til 19.januar
            periode.ukedager() shouldBe 15
            val dagsummer = listOf(VerdiBeregnetDagsum(periode, 100, 200))

            val riktigSvar = Math.round(((100 * periode.ukedager()) / 200.0) * 1.4).toInt()
            riktigSvar shouldBe 11
            Dagsum.beregnTabellkortDager(dagsummer).totalAntallDager() shouldBe riktigSvar
        }

        test("Verdiberegnet ytelse med 12,5 dager rundes opp til 18 etter økning med 40 prosent") {
            val periode = 1.januar til 2.februar
            periode.ukedager() shouldBe 25
            val dagsummer = listOf(VerdiBeregnetDagsum(periode, 100, 200))

            val riktigSvar = Math.round(((100 * periode.ukedager()) / 200.0) * 1.4).toInt()
            riktigSvar shouldBe 18
            Dagsum.beregnTabellkortDager(dagsummer).totalAntallDager() shouldBe riktigSvar
        }
    })
