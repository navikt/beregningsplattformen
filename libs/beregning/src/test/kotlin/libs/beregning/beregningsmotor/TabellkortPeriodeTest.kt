package libs.beregning.beregningsmotor

import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalDateTime

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import libs.beregning.DatoIntervall
import libs.beregning.DelberegningType
import libs.beregning.EkstraInfo
import libs.beregning.LinjeKlassekode
import libs.beregning.TekstEkstraInfo
import libs.beregning.TestUtil.oppdragFraFil
import libs.beregning.aktoer.AktoerId
import libs.beregning.dataklasser.BeregningsStatus
import libs.beregning.fordeler.BeregningsFordeler
import libs.beregning.fordeler.BeregningsScratchpad
import libs.beregning.fordeler.OppdragDelperiode
import libs.beregning.fordeler.SkatteKontekst
import libs.beregning.fordeler.Ytelselinje
import libs.beregning.oppdrag.Oppdrag
import libs.beregning.oppdrag.OppdragId
import libs.beregning.oppdrag.Oppdragslinje
import libs.beregning.oppdrag.TypeSats
import libs.beregning.oppdrag.YtelseKlasseKode
import libs.beregning.oppdrag.YtelseKlasseKodeRef
import libs.beregning.testFordelingInput
import libs.beregning.trekk.Faggruppe
import libs.beregning.trekk.FagomraadeKode
import libs.domene.skattekort.Forskuddstrekk
import libs.domene.skattekort.ForskuddstrekkKode
import libs.domene.skattekort.ForskuddstrekkType
import libs.domene.skattekort.Skattekort
import libs.tid.Periode.LukketPeriode
import libs.tid.februar
import libs.tid.januar
import libs.tid.til

class TabellkortPeriodeTest :
    FunSpec({
        data class KalenderEksempel(
            val navn: String,
            val perioder: List<LukketPeriode>,
            val forventet: List<Pair<LukketPeriode, List<Int>>>,
        )

        val kalenderEksempler =
            listOf(
                KalenderEksempel(
                    "en omsluttende kalenderperiode deles i tre",
                    listOf(1.januar til 31.januar, 8.januar til 22.januar),
                    listOf((1.januar til 7.januar) to listOf(0), (8.januar til 22.januar) to listOf(0, 1), (23.januar til 31.januar) to listOf(0)),
                ),
                KalenderEksempel(
                    "delvis overlappende kalenderperioder deles i tre",
                    listOf(1.januar til 20.januar, 10.januar til 31.januar),
                    listOf((1.januar til 9.januar) to listOf(0), (10.januar til 20.januar) to listOf(0, 1), (21.januar til 31.januar) to listOf(1)),
                ),
                KalenderEksempel(
                    "kalenderperioder har samme startdato",
                    listOf(1.januar til 31.januar, 1.januar til 10.januar),
                    listOf((1.januar til 10.januar) to listOf(0, 1), (11.januar til 31.januar) to listOf(0)),
                ),
                KalenderEksempel(
                    "kalenderperioder har samme sluttdato",
                    listOf(1.januar til 31.januar, 8.januar til 31.januar),
                    listOf((1.januar til 7.januar) to listOf(0), (8.januar til 31.januar) to listOf(0, 1)),
                ),
                KalenderEksempel(
                    "kalenderperioder har identiske datoer",
                    listOf(1.januar til 31.januar, 1.januar til 31.januar),
                    listOf((1.januar til 31.januar) to listOf(0, 1)),
                ),
                KalenderEksempel(
                    "tilstøtende kalenderperioder beholder hver sin kilde",
                    listOf(1.januar til 15.januar, 16.januar til 31.januar),
                    listOf((1.januar til 15.januar) to listOf(0), (16.januar til 31.januar) to listOf(1)),
                ),
                KalenderEksempel(
                    "to av tre kalenderperioder har samme startdato",
                    listOf(1.januar til 31.januar, 8.januar til 22.januar, 8.januar til 15.januar),
                    listOf(
                        (1.januar til 7.januar) to listOf(0),
                        (8.januar til 15.januar) to listOf(0, 1, 2),
                        (16.januar til 22.januar) to listOf(0, 1),
                        (23.januar til 31.januar) to listOf(0),
                    ),
                ),
                KalenderEksempel(
                    "tre kalenderperioder overlapper",
                    listOf(1.januar til 31.januar, 8.januar til 22.januar, 15.januar til 25.januar),
                    listOf(
                        (1.januar til 7.januar) to listOf(0),
                        (8.januar til 14.januar) to listOf(0, 1),
                        (15.januar til 22.januar) to listOf(0, 1, 2),
                        (23.januar til 25.januar) to listOf(0, 2),
                        (26.januar til 31.januar) to listOf(0),
                    ),
                ),
            )

        kalenderEksempler.forEach { eksempel ->
            test("bevarer kildene når ${eksempel.navn}") {
                val kilder = eksempel.perioder.map { tabellkortPeriode(FagomraadeKode.SP, DatoIntervall(it.fom, it.tom)) }
                val dagsummer = kilder.map(Dagsum::fromTabellkortPeriode)

                listOf(dagsummer, dagsummer.reversed()).forEach { input ->
                    val resultat = Dagsum.beregnTabellkortDager(input)

                    resultat.kalenderDagerGrunnlag.map { it.periode } shouldBe eksempel.forventet.map { it.first }
                    resultat.kalenderDagerGrunnlag.zip(eksempel.forventet).forEach { (dagsum, forventet) ->
                        dagsum.kilder shouldContainExactlyInAnyOrder forventet.second.map { kilder[it] }
                    }
                    resultat.verdiDagerGrunnlag shouldBe emptyList<Dagsum.VerdiBeregnetDagsum>()
                    resultat.totalAntallDager() shouldBe eksempel.forventet.sumOf { it.first.dager() }
                }
            }
        }

        test("bevarer kildene når en verdiperiode deler overlappende kalenderperioder") {
            val a = tabellkortPeriode(FagomraadeKode.SP, DatoIntervall(1.januar, 31.januar))
            val b = tabellkortPeriode(FagomraadeKode.SP, DatoIntervall(8.januar, 22.januar))
            val c = tabellkortPeriode(FagomraadeKode.AAP, DatoIntervall(15.januar, 18.januar), vedtakssats = "200")
            val dagsummer = listOf(a, b, c).map(Dagsum::fromTabellkortPeriode)

            listOf(dagsummer, dagsummer.reversed()).forEach { input ->
                val resultat = Dagsum.beregnTabellkortDager(input)

                resultat.kalenderDagerGrunnlag.map { it.periode } shouldBe
                    listOf(1.januar til 7.januar, 8.januar til 14.januar, 19.januar til 22.januar, 23.januar til 31.januar)
                resultat.kalenderDagerGrunnlag.zip(listOf(listOf(a), listOf(a, b), listOf(a, b), listOf(a))).forEach { (dagsum, forventet) ->
                    dagsum.kilder shouldContainExactlyInAnyOrder forventet
                }
                resultat.verdiDagerGrunnlag.single().kilder shouldBe listOf(c)
                resultat.verdiDagerGrunnlag.single().periode shouldBe (15.januar til 18.januar)
                resultat.kalenderDager shouldBe 27
                resultat.totalAntallDager() shouldBe 29
            }
        }

        test("bevarer alle verdikildene i overlappet") {
            val a = tabellkortPeriode(FagomraadeKode.AAP, DatoIntervall(1.januar, 31.januar), vedtakssats = "200")
            val b = tabellkortPeriode(FagomraadeKode.AAP, DatoIntervall(8.januar, 22.januar), sats = "300", vedtakssats = "400")
            val dagsummer = listOf(a, b).map(Dagsum::fromTabellkortPeriode)

            listOf(dagsummer, dagsummer.reversed()).forEach { input ->
                val resultat = Dagsum.beregnTabellkortDager(input)

                resultat.verdiDagerGrunnlag.map { it.periode } shouldBe listOf(1.januar til 7.januar, 8.januar til 22.januar, 23.januar til 31.januar)
                resultat.verdiDagerGrunnlag.zip(listOf(listOf(a), listOf(a, b), listOf(a))).forEach { (dagsum, forventet) ->
                    dagsum.kilder shouldContainExactlyInAnyOrder forventet
                }
                resultat.verdiDagerGrunnlag[1].sats.compareTo(BigDecimal("400")) shouldBe 0
                resultat.verdiDagerGrunnlag[1].vedtakssats.compareTo(BigDecimal("600")) shouldBe 0
                resultat.totalAntallDager() shouldBe 19
            }
        }

        test("bevarer verdikildene når like satser følger etter hverandre") {
            val a = tabellkortPeriode(FagomraadeKode.AAP, DatoIntervall(1.januar, 2.januar), vedtakssats = "600")
            val b = tabellkortPeriode(FagomraadeKode.AAP, DatoIntervall(3.januar, 4.januar), vedtakssats = "600")
            val c = tabellkortPeriode(FagomraadeKode.AAP, DatoIntervall(5.januar, 6.februar), vedtakssats = "600")
            val dagsummer = listOf(a, b, c).map(Dagsum::fromTabellkortPeriode)

            listOf(dagsummer, dagsummer.reversed()).forEach { input ->
                val resultat = Dagsum.beregnTabellkortDager(input)

                resultat.verdiDagerGrunnlag.map { it.periode } shouldBe
                    listOf(1.januar til 2.januar, 3.januar til 4.januar, 5.januar til 6.februar)
                resultat.verdiDagerGrunnlag.map { it.kilder } shouldBe listOf(listOf(a), listOf(b), listOf(c))
                resultat.totalAntallDager() shouldBe 4
            }
        }

        test("Ekstrainfo bruker samlet grunnlag for påslag uten heltallsavrunding per del") {
            val a = tabellkortPeriode(FagomraadeKode.AAP, DatoIntervall(1.januar, 3.januar), vedtakssats = "200")
            val b = tabellkortPeriode(FagomraadeKode.AAP, DatoIntervall(4.januar, 11.januar), vedtakssats = "200")
            val dager = listOf(a, b).beregnTabellkortDager()

            dager.ekstraInfo()

            val infoA =
                a.scratchpad.ekstraInfo
                    .filterIsInstance<TekstEkstraInfo>()
                    .single()
            val infoB =
                b.scratchpad.ekstraInfo
                    .filterIsInstance<TekstEkstraInfo>()
                    .single()
            infoA.grunn shouldBe EkstraInfo.Reasons.SKATT_TABELL_VERDIBEREGNET_PERIODE
            infoA.verdier.mapValues { it.value.verdi } shouldBe
                mapOf("bruttoYtelse" to "300", "vedtakssats" to "200", "arbeidsdager" to "3", "skattedager" to "2.10", "dagerGrunnlag" to "1.50")
            infoB.verdier.getValue("skattedager").verdi shouldBe "4.20"
            infoB.verdier.getValue("dagerGrunnlag").verdi shouldBe "3.00"
            dager.totalAntallDager() shouldBe 6
        }

        test("Ekstrainfo viser daggrunnlaget uten 40 prosent påslag") {
            val periode = tabellkortPeriode(FagomraadeKode.AAP, DatoIntervall(1.januar, 3.januar))
            val dager = listOf(periode).beregnTabellkortDager()

            dager.ekstraInfo()

            val info =
                periode.scratchpad.ekstraInfo
                    .filterIsInstance<TekstEkstraInfo>()
                    .single()
            info.verdier.getValue("dagerGrunnlag").verdi shouldBe "3.00"
            info.verdier.getValue("skattedager").verdi shouldBe "3"
            info.toString() shouldBe
                "Verdiberegnet tabellkortdager-partisjon: brutto ytelse 300, vedtakssats 100, arbeidsdager 3, skattedager 3 (3.00)"
            dager.totalAntallDager() shouldBe 3
        }

        test("Ekstrainfo viser daggrunnlaget før 40 prosent påslag og sluttavrunding") {
            val periode = tabellkortPeriode(FagomraadeKode.AAP, DatoIntervall(1.januar, 19.januar), vedtakssats = "200")
            val dager = listOf(periode).beregnTabellkortDager()

            dager.ekstraInfo()

            val info =
                periode.scratchpad.ekstraInfo
                    .filterIsInstance<TekstEkstraInfo>()
                    .single()
            info.verdier.getValue("dagerGrunnlag").verdi shouldBe "7.50"
            info.verdier.getValue("skattedager").verdi shouldBe "10.50"
            dager.totalAntallDager() shouldBe 11
        }

        test("Ekstrainfo avrunder dagerGrunnlag til to desimaler med HALF_UP") {
            val periode = tabellkortPeriode(FagomraadeKode.AAP, DatoIntervall(1.januar, 1.januar), sats = "201", vedtakssats = "200")
            val dager = listOf(periode).beregnTabellkortDager()

            dager.ekstraInfo()

            val info =
                periode.scratchpad.ekstraInfo
                    .filterIsInstance<TekstEkstraInfo>()
                    .single()
            info.verdier.getValue("dagerGrunnlag").verdi shouldBe "1.01"
            info.verdier.getValue("skattedager").verdi shouldBe "1.01"
        }

        test("Avrunding i ekstrainfo endrer ikke beregningen ved terskelen for påslag") {
            val periode = tabellkortPeriode(FagomraadeKode.AAP, DatoIntervall(1.januar, 9.januar), sats = "4499.99", vedtakssats = "7000")
            val dager = listOf(periode).beregnTabellkortDager()

            dager.ekstraInfo()

            val info =
                periode.scratchpad.ekstraInfo
                    .filterIsInstance<TekstEkstraInfo>()
                    .single()
            info.verdier.getValue("dagerGrunnlag").verdi shouldBe "4.50"
            info.verdier.getValue("skattedager").verdi shouldBe "4.50"
            dager.totalAntallDager() shouldBe 4
        }

        test("Ekstrainfo utelater desimalene når skattedager med påslag er et helt tall") {
            val periode = tabellkortPeriode(FagomraadeKode.AAP, DatoIntervall("2026-03-14", "2026-03-27"), sats = "500", vedtakssats = "500")
            val dager = listOf(periode).beregnTabellkortDager()

            dager.ekstraInfo()

            periode.scratchpad.ekstraInfo
                .single()
                .toString() shouldBe
                "Verdiberegnet tabellkortdager-partisjon: brutto ytelse 5000, vedtakssats 500, arbeidsdager 10, skattedager 14 (10.00)"
        }

        test("Ekstrainfo beregner påslag før visningsavrunding av grunnlaget") {
            val periode = tabellkortPeriode(FagomraadeKode.AAP, DatoIntervall(1.januar, 9.januar), sats = "6444", vedtakssats = "10000")
            val dager = listOf(periode).beregnTabellkortDager()

            dager.ekstraInfo()

            val info =
                periode.scratchpad.ekstraInfo
                    .filterIsInstance<TekstEkstraInfo>()
                    .single()
            info.verdier.getValue("dagerGrunnlag").verdi shouldBe "4.51"
            info.verdier.getValue("skattedager").verdi shouldBe "6.32"
        }

        test("Ekstrainfo for kalenderoverlapp legges bare på scratchpadene som bidrar") {
            val a = tabellkortPeriode(FagomraadeKode.SP, DatoIntervall(1.januar, 31.januar))
            val b = tabellkortPeriode(FagomraadeKode.SP, DatoIntervall(8.januar, 22.januar))
            val dager = listOf(a, b).beregnTabellkortDager()

            dager.ekstraInfo()

            val infoA = a.scratchpad.ekstraInfo.filterIsInstance<TekstEkstraInfo>()
            val infoB =
                b.scratchpad.ekstraInfo
                    .filterIsInstance<TekstEkstraInfo>()
                    .single()
            infoA shouldHaveSize 3
            infoA.map { it.verdier.getValue("fom").verdi } shouldBe listOf("2024-01-01", "2024-01-08", "2024-01-23")
            infoB.grunn shouldBe EkstraInfo.Reasons.SKATT_TABELL_KALENDERBEREGNET_PERIODE
            infoB.verdier.mapValues { it.value.verdi } shouldBe
                mapOf("fom" to "2024-01-08", "tom" to "2024-01-22", "kalenderdager" to "15")
            infoA[1] shouldBe infoB
            dager.totalAntallDager() shouldBe 31
        }

        test("Ekstrainfo dupliseres ikke når flere kilder har samme scratchpad") {
            val a = tabellkortPeriode(FagomraadeKode.SP, DatoIntervall(1.januar, 31.januar))
            val b = tabellkortPeriode(FagomraadeKode.SP, DatoIntervall(8.januar, 22.januar)).copy(scratchpad = a.scratchpad)
            val dager = listOf(a, b).beregnTabellkortDager()

            dager.ekstraInfo()
            dager.ekstraInfo()

            a.scratchpad.ekstraInfo shouldHaveSize 3
        }

        test("Ekstrainfo bruker summerte satser og riktige dager bare i verdioverlappet") {
            val a = tabellkortPeriode(FagomraadeKode.AAP, DatoIntervall(1.januar, 31.januar), vedtakssats = "200")
            val b = tabellkortPeriode(FagomraadeKode.DP, DatoIntervall(8.januar, 22.januar), sats = "300", vedtakssats = "400")
            val dager = listOf(a, b).beregnTabellkortDager()

            dager.ekstraInfo()

            val infoA = a.scratchpad.ekstraInfo.filterIsInstance<TekstEkstraInfo>()
            val infoB =
                b.scratchpad.ekstraInfo
                    .filterIsInstance<TekstEkstraInfo>()
                    .single()
            infoA shouldHaveSize 3
            infoB.verdier.mapValues { it.value.verdi } shouldBe
                mapOf(
                    "bruttoYtelse" to "4400",
                    "vedtakssats" to "600",
                    "arbeidsdager" to "11",
                    "dagerGrunnlag" to "7.33",
                    "skattedager" to "10.27",
                )
            infoA[1] shouldBe infoB
            dager.totalAntallDager() shouldBe 19
        }

        test("Ekstrainfo skiller kalenderdager fra verdidager uten å gi verdiinfo til kalenderkilden") {
            val a = tabellkortPeriode(FagomraadeKode.SP, DatoIntervall(1.januar, 31.januar))
            val b = tabellkortPeriode(FagomraadeKode.AAP, DatoIntervall(8.januar, 22.januar), vedtakssats = "200")
            val dager = listOf(a, b).beregnTabellkortDager()

            dager.ekstraInfo()

            a.scratchpad.ekstraInfo
                .filterIsInstance<TekstEkstraInfo>()
                .map { it.grunn } shouldBe
                listOf(EkstraInfo.Reasons.SKATT_TABELL_KALENDERBEREGNET_PERIODE, EkstraInfo.Reasons.SKATT_TABELL_KALENDERBEREGNET_PERIODE)
            val verdiInfo =
                b.scratchpad.ekstraInfo
                    .filterIsInstance<TekstEkstraInfo>()
                    .single()
            verdiInfo.grunn shouldBe EkstraInfo.Reasons.SKATT_TABELL_VERDIBEREGNET_PERIODE
            verdiInfo.verdier.getValue("dagerGrunnlag").verdi shouldBe "5.50"
            dager.totalAntallDager() shouldBe 24
        }

        test("En kalenderkilde som er helt dekket av verdiberegning får ingen kalenderforklaring") {
            val a = tabellkortPeriode(FagomraadeKode.SP, DatoIntervall(8.januar, 22.januar))
            val b = tabellkortPeriode(FagomraadeKode.AAP, DatoIntervall(1.januar, 31.januar), vedtakssats = "200")
            val dager = listOf(a, b).beregnTabellkortDager()

            dager.ekstraInfo()

            a.scratchpad.ekstraInfo shouldHaveSize 0
            b.scratchpad.ekstraInfo shouldHaveSize 1
        }

        test("verdiberegnet should derive day count and part info from tabellkort periode") {
            val periode = tabellkortPeriode(FagomraadeKode.AAP)

            periode.tabellkortPeriodetype() shouldBe FagomraadeKode.AAP.tabellkortPeriodetype
            val dager = listOf(periode).beregnTabellkortDager()
            dager.ekstraInfo()
            val ekstraInfo = periode.scratchpad.ekstraInfo

            dager.totalAntallDager() shouldBe 2
            ekstraInfo shouldHaveSize 1
        }

        test("To overlappende tabellkortperioder skal regnes riktig") {
            val days =
                (DatoIntervall("2026-05-05", "2026-05-08").hverdager.size * 100) / 100.0 +
                    (DatoIntervall("2026-05-09", "2026-05-15").hverdager.size * (100 + 125)) / (100.0 + 200.0) +
                    (DatoIntervall("2026-05-16", "2026-05-25").hverdager.size * (125)) / (200.0)

            val verdiberegnetPeriode1 = tabellkortPeriode(FagomraadeKode.AAP, DatoIntervall("2026-05-05", "2026-05-15"), sats = "100", vedtakssats = "100")
            val verdiberegnetPeriode2 = tabellkortPeriode(FagomraadeKode.DP, DatoIntervall("2026-05-09", "2026-05-25"), sats = "125", vedtakssats = "200")

            val dager = listOf(verdiberegnetPeriode1, verdiberegnetPeriode2).beregnTabellkortDager()
            dager.ekstraInfo()

            dager.totalAntallDager() shouldBe Math.round(days * 1.4).toInt()
            verdiberegnetPeriode1.scratchpad.ekstraInfo shouldHaveSize 2
            verdiberegnetPeriode2.scratchpad.ekstraInfo shouldHaveSize 2
        }

        test("kalenderberegnet should derive day count from tabellkort periode") {
            val periode = tabellkortPeriode(FagomraadeKode.SP)

            periode.tabellkortPeriodetype() shouldBe FagomraadeKode.SP.tabellkortPeriodetype

            val dager = listOf(periode).beregnTabellkortDager()
            dager.ekstraInfo()
            val ekstraInfo = periode.scratchpad.ekstraInfo

            dager.totalAntallDager() shouldBe 2
            ekstraInfo shouldHaveSize 1
        }

        test("should preserve verdiberegnet part info when mixing tabellkort period types") {
            val verdiberegnetPeriode = tabellkortPeriode(FagomraadeKode.AAP)
            val kalenderberegnetPeriode = tabellkortPeriode(FagomraadeKode.SP)

            val dager = listOf(verdiberegnetPeriode, kalenderberegnetPeriode).beregnTabellkortDager()
            dager.ekstraInfo()
            val ekstraInfo = verdiberegnetPeriode.scratchpad.ekstraInfo

            dager.totalAntallDager() shouldBe 2
            ekstraInfo shouldHaveSize 1
            kalenderberegnetPeriode.scratchpad.ekstraInfo shouldHaveSize 0
        }

        test("skal gi hovedarbeidsgivers tabellskatt standard klassekode og reskontrokonto") {
            val periode = DatoIntervall("2026-03-02", "2026-03-06")
            val skattekort =
                Skattekort(
                    personident = "01010112345",
                    inntektsaar = 2026,
                    kilde = "TEST",
                    identifikator = 1,
                    utstedtDato = LocalDate.parse("2026-01-01"),
                    forskuddsTrekk =
                        listOf(
                            Forskuddstrekk(
                                typeForskuddsTrekk = ForskuddstrekkType.TABELLKORT,
                                trekkKode = ForskuddstrekkKode.LOENN_FRA_NAV,
                                trekktabell = "8010",
                                prosentsats = BigDecimal("30"),
                            ),
                        ),
                )
            val fordelingsmotor = Beregningsmotor(Ytelsesmotor(), Trekkmotor(), Skattemotor())
            val kontekst =
                BeregningsFordeler(fordelingsmotor).byggBeregningsmotorKontekst(
                    periode = periode,
                    oppdrag = listOf(oppdragFraFil("testdata/SkattemotorTest/simple.xml").copy(id = OppdragId(1))),
                    trekk = emptyList(),
                    input = testFordelingInput(),
                    skatteKontekst =
                        SkatteKontekst(
                            skattekort = skattekort,
                            allokeringer = mapOf(ForskuddstrekkKode.LOENN_FRA_NAV to Faggruppe.ARBYT),
                        ),
                    relaterteBeregninger = emptyList(),
                    overføringsdato = LocalDate.parse("2026-10-19"),
                    beregnet = LocalDateTime.parse("2026-10-19T00:00:00"),
                )

            val resultat = Skattemotor().beregnSkatteTrekk(Ytelsesmotor().beregnYtelse(kontekst))
            val skattelinjer =
                resultat.segmenter
                    .flatMap { it.scratchpad.values }
                    .flatMap { it.beregninger.values }
                    .flatten()
                    .filter { it.type == DelberegningType.SKATT }

            skattelinjer.isNotEmpty() shouldBe true
            skattelinjer.forEach { skattelinje ->
                skattelinje.satsType shouldBe libs.beregning.dataklasser.Satstype.TABELL
                skattelinje.kodeKlasse shouldBe LinjeKlassekode.Skatt("FSKTSKAT")
                skattelinje.reskontroKonto shouldBe "0510000"
                skattelinje.ekstra.filterIsInstance<TekstEkstraInfo>().any { it.grunn == EkstraInfo.Reasons.SKATT_TABELL_HOVEDARBEIDSGIVER } shouldBe true
            }

            val dagforklaringer =
                resultat.segmenter
                    .flatMap { it.scratchpad.values }
                    .flatMap { it.ekstraInfo }
                    .filterIsInstance<TekstEkstraInfo>()
            dagforklaringer.any {
                it.grunn == EkstraInfo.Reasons.SKATT_TABELL_VERDIBEREGNET_PERIODE || it.grunn == EkstraInfo.Reasons.SKATT_TABELL_KALENDERBEREGNET_PERIODE
            } shouldBe true
            dagforklaringer.none { it.grunn == EkstraInfo.Reasons.SKATT_TABELL_VERDIBEREGNET_PARTISJON } shouldBe true
        }
    })

private fun tabellkortPeriode(
    fagomraade: FagomraadeKode,
    periode: DatoIntervall =
        DatoIntervall(
            fom = LocalDate.parse("2026-01-05"),
            tom = LocalDate.parse("2026-01-06"),
        ),
    sats: String = "100",
    vedtakssats: String = "100",
): TabellkortPeriode {
    val oppdrag =
        Oppdrag(
            id = OppdragId(1),
            fagsystemId = "TEST",
            fagomraade = fagomraade,
            bruker = "test",
            tidspktReg = LocalDateTime.parse("2026-01-01T00:00:00"),
        ).medOppdragslinjer(
            listOf(
                Oppdragslinje(
                    linjeId = 1,
                    delytelseId = "1",
                    sats = BigDecimal(sats),
                    typeSats = TypeSats.DAG,
                    datoVedtakFom = LocalDate.parse("2026-01-05"),
                    vedtakId = "vedtak-1",
                    kodeKlasse = YtelseKlasseKode(kode = YtelseKlasseKodeRef("KLASSE"), beskrivelse = "Test", grunnlagSkatt = false, grunnlagTrekk = false, fagomraader = emptyList()),
                    bruker = "test",
                    tidspktReg = LocalDateTime.parse("2026-01-01T00:00:00"),
                    vedtakssats = BigDecimal(vedtakssats),
                ),
            ),
        )

    val delperiode =
        OppdragDelperiode(
            periode = periode,
            konto = "1234",
            gjelder = AktoerId(1),
            beregnet = LocalDateTime.parse("2026-01-01T00:00:00"),
            utbetalesTil = null,
            status = BeregningsStatus.BEREGNET,
            trekk = emptyList(),
            ekstraInfo = mutableListOf(),
            overfoeringsdato = null,
            tidligereTrukneTrekkvedtakIMaaneden = emptySet(),
            ytelselinjer =
                oppdrag.alleOppdragslinjer.map {
                    Ytelselinje(
                        sats = it.sats,
                        vedtakssats = it.vedtakssats,
                        ytelseKlassekode = it.kodeKlasse,
                    )
                },
            oppdragId = oppdrag.id!!,
            fagomraade = oppdrag.fagomraade,
        )

    return TabellkortPeriode(
        delperiode = delperiode,
        scratchpad = BeregningsScratchpad(),
        skatteGrunnlag = BigDecimal("200"),
        forskuddstrekk =
            Forskuddstrekk(
                typeForskuddsTrekk = ForskuddstrekkType.TABELLKORT,
                trekkKode = ForskuddstrekkKode.LOENN_FRA_HOVEDARBEIDSGIVER,
                trekktabell = "1",
            ),
    )
}
