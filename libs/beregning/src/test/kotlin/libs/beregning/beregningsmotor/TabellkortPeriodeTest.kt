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
import libs.beregning.skattekort.domain.Forskuddstrekk
import libs.beregning.skattekort.domain.ForskuddstrekkKode
import libs.beregning.skattekort.domain.ForskuddstrekkType
import libs.beregning.skattekort.domain.Skattekort
import libs.beregning.testFordelingInput
import libs.beregning.trekk.Faggruppe
import libs.beregning.trekk.FagomraadeKode

class TabellkortPeriodeTest :
    FunSpec({
        test("verdiberegnet should derive day count and part info from tabellkort periode") {
            val periode = tabellkortPeriode(FagomraadeKode.AAP)

            periode.tabellkortPeriodetype() shouldBe FagomraadeKode.AAP.tabellkortPeriodetype
            periode.tilSkattTabellDagerPerioder() shouldHaveSize 1

            val (dager, ekstraInfo) = listOf(periode).beregnTabellkortDager()

            dager shouldBe 3
            ekstraInfo shouldHaveSize 1
        }

        test("kalenderberegnet should derive day count from tabellkort periode") {
            val periode = tabellkortPeriode(FagomraadeKode.SP)

            periode.tabellkortPeriodetype() shouldBe FagomraadeKode.SP.tabellkortPeriodetype
            periode.tilSkattTabellDagerPerioder() shouldHaveSize 1

            val (dager, ekstraInfo) = listOf(periode).beregnTabellkortDager()

            dager shouldBe 2
            ekstraInfo shouldHaveSize 0
        }

        test("should preserve verdiberegnet part info when mixing tabellkort period types") {
            val verdiberegnetPeriode = tabellkortPeriode(FagomraadeKode.AAP)
            val kalenderberegnetPeriode = tabellkortPeriode(FagomraadeKode.SP)

            val (dager, ekstraInfo) = listOf(verdiberegnetPeriode, kalenderberegnetPeriode).beregnTabellkortDager()

            dager shouldBe 5
            ekstraInfo shouldHaveSize 1
        }

        test("skal gi hovedarbeidsgivers tabellskatt standard klassekode og reskontrokonto") {
            val periode = DatoIntervall("2026-03-02", "2026-03-06")
            val skattekort =
                Skattekort(
                    aktoerId = AktoerId(1),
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

private fun tabellkortPeriode(fagomraade: FagomraadeKode): TabellkortPeriode {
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
                    sats = BigDecimal("100"),
                    typeSats = TypeSats.DAG,
                    datoVedtakFom = LocalDate.parse("2026-01-05"),
                    vedtakId = "vedtak-1",
                    kodeKlasse = YtelseKlasseKode(kode = YtelseKlasseKodeRef("KLASSE"), beskrivelse = "Test", grunnlagSkatt = false, grunnlagTrekk = false, fagomraader = emptyList()),
                    bruker = "test",
                    tidspktReg = LocalDateTime.parse("2026-01-01T00:00:00"),
                    vedtakssats = BigDecimal("100"),
                ),
            ),
        )

    val delperiode =
        OppdragDelperiode(
            periode =
                DatoIntervall(
                    fom = LocalDate.parse("2026-01-05"),
                    tom = LocalDate.parse("2026-01-06"),
                ),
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
