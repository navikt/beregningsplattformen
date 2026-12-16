package apps.beregningsplattform.beregningssammenlikner

import java.math.BigDecimal
import java.time.LocalDate

import domene.skattekort.Skattekort
import domene.stormaskinberegning.Beregningsdata
import libs.beregning.DelberegningType
import libs.beregning.fordeler.SkatteKontekst
import libs.beregningsflyt.Beregningsflyt
import libs.beregningsflyt.Beregningsgrunnlag
import libs.log.open
import libs.log.sensitive
import libs.oppdrag.OppdragId
import libs.oppdrag.Oppdragstidslinje
import libs.tid.Periode

object Sammenlikningsflyt {
    val beregningsflyt = Beregningsflyt()

    fun sammenlikne(
        oppdrag: Set<OppdragId>,
        beregning: Beregningsdata,
        tidslinje: Oppdragstidslinje,
        skattekort: Skattekort?,
    ) {
        if (tidslinje.isEmpty()) {
            open.info("Fant ikke oppdrag som matcher stormaskinberegning på $oppdrag")
            return
        }

        val fom = beregning.beregningsdetaljer.beregningsdetalj.minOfOrNull { it.fomDato } ?: return sensitive.info("Fant ikke fomDato på beregning $beregning tilhørende $oppdrag")
        val tom = beregning.beregningsdetaljer.beregningsdetalj.maxOf { it.tomDato }

        val grunnlag =
            Beregningsgrunnlag(
                beregningsperiode = Periode.LukketPeriode(fom, tom),
                oppdragstidslinje = tidslinje,
                skatteKontekst = SkatteKontekst(skattekort, emptyMap()),
                trekkVedtak = emptyList(),
                beregningstidspunkt = beregning.tidsPktReg,
                overføres = LocalDate.now(),
                relaterteBeregninger = emptyList(),
                tilgjengeligFrikortbeløp = BigDecimal.ZERO,
            )

        val resultat = beregningsflyt.beregn(grunnlag)

        val stormaskinSum = mutableMapOf<String, BigDecimal>()
        beregning.beregningsdetaljer.beregningsdetalj.forEach { detalj ->
            when (detalj.trekkType) {
                "FSKT", "UKST", "SSKT", "KSKT" -> stormaskinSum.compute("SKATT") { _, v -> (v ?: BigDecimal.ZERO).add(detalj.belop) }
                null -> stormaskinSum.compute("YTELSE") { _, v -> (v ?: BigDecimal.ZERO).add(detalj.belop) }
                else -> stormaskinSum.compute("TREKK") { _, v -> (v ?: BigDecimal.ZERO).add(detalj.belop) }
            }
        }

        val sum = mutableMapOf<String, BigDecimal>()
        resultat.second.forEach { beregning ->
            beregning.delberegning.forEach { delberegning ->
                delberegning.linjer.forEach { linje ->
                    when (linje.type) {
                        DelberegningType.YTELSE -> sum.compute("YTELSE") { _, v -> (v ?: BigDecimal.ZERO).add(linje.beloep) }
                        DelberegningType.TREKK -> sum.compute("TREKK") { _, v -> (v ?: BigDecimal.ZERO).add(linje.beloep) }
                        DelberegningType.SKATT -> sum.compute("SKATT") { _, v -> (v ?: BigDecimal.ZERO).add(linje.beloep) }
                        else -> {}
                    }
                }
            }
        }

        if (stormaskinSum != sum) {
            open.info("Mismatch between stormaskinSum and sum: stormaskinSum=$stormaskinSum, sum=$sum på beregning av $oppdrag ")
        } else {
            open.info("Vi regnet faktisk riktig på $oppdrag!")
        }
    }
}
