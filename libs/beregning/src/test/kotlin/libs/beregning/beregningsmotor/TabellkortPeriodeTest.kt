package libs.beregning.beregningsmotor

import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalDateTime

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import libs.beregning.DatoIntervall
import libs.beregning.DelberegningType
import libs.beregning.LinjeKlassekode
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

class TabellkortPeriodeTest :
    FunSpec({
        test("verdiberegnet should derive day count and part info from tabellkort periode") {
            val periode = tabellkortPeriode(FagomraadeKode.AAP)

            periode.tabellkortPeriodetype() shouldBe FagomraadeKode.AAP.tabellkortPeriodetype
            periode.tilSkattTabellDagerPerioder() shouldHaveSize 1

            val dager = listOf(periode).beregnTabellkortDager()
            val ekstraInfo = listOf(periode).samleEkstraInfo()

            dager shouldBe 3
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
            val ekstraInfo = listOf(verdiberegnetPeriode1, verdiberegnetPeriode2).samleEkstraInfo()
            dager shouldBe Math.round(days * 1.4).toInt()
        }

        test("kalenderberegnet should derive day count from tabellkort periode") {
            val periode = tabellkortPeriode(FagomraadeKode.SP)

            periode.tabellkortPeriodetype() shouldBe FagomraadeKode.SP.tabellkortPeriodetype
            periode.tilSkattTabellDagerPerioder() shouldHaveSize 1

            val dager = listOf(periode).beregnTabellkortDager()
            val ekstraInfo = listOf(periode).samleEkstraInfo()

            dager shouldBe 2
            ekstraInfo shouldHaveSize 0
        }

        test("should preserve verdiberegnet part info when mixing tabellkort period types") {
            val verdiberegnetPeriode = tabellkortPeriode(FagomraadeKode.AAP)
            val kalenderberegnetPeriode = tabellkortPeriode(FagomraadeKode.SP)

            val dager = listOf(verdiberegnetPeriode, kalenderberegnetPeriode).beregnTabellkortDager()
            val ekstraInfo = listOf(verdiberegnetPeriode, kalenderberegnetPeriode).samleEkstraInfo()

            dager shouldBe 2
            ekstraInfo shouldHaveSize 1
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
            }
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
