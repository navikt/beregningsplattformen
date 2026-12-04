package libs.beregning.beregningsmotor

import java.math.BigDecimal
import java.math.BigDecimal.ZERO
import java.time.LocalDate

import libs.beregning.Beregning
import libs.beregning.Dagbeloep
import libs.beregning.DatoIntervall
import libs.beregning.DelberegningType
import libs.beregning.Delberegningslinje
import libs.beregning.EkstraInfo.Reasons
import libs.beregning.EkstraInfoDsl.verdi
import libs.beregning.LinjeKlassekode
import libs.beregning.TekstEkstraInfo
import libs.beregning.dataklasser.Satstype
import libs.beregning.fordeler.BeregningsScratchpad
import libs.beregning.fordeler.BeregningsmotorKontekst
import libs.beregning.fordeler.Ytelselinje
import libs.beregning.isWeekday
import libs.beregning.oppdrag.OppdragId
import libs.beregning.util.BigDecimalUtils
import mu.KotlinLogging

class
Ytelsesmotor {
    private val logger = KotlinLogging.logger {}

    fun beregnYtelse(kontekst: BeregningsmotorKontekst): BeregningsmotorKontekst {
        kontekst.segmenter.forEach { segment ->
            segment.delperioder.forEach { content ->
                val delperiode = content.periode

                // På dette tidspunktet er linjeperiodene trimmet i henhold til kjederegler.

                content.ytelselinjer.forEach { linje ->
                    val scratchpad = segment.scratchpad.getOrPut(content.oppdragId) { BeregningsScratchpad() }
                    val dagsBeloep = delperiode.dager.map { linje.beloepForDag(it) }
                    scratchpad.kapasitetStyring.addYtelse(dagsBeloep)

                    val harDagVerdier = dagsBeloep.any { it.beloep.compareTo(ZERO) != 0 }

                    val ytelseBeregning =
                        Delberegningslinje(
                            type = DelberegningType.YTELSE,
                            dagsbeloep = if (harDagVerdier) dagsBeloep else emptyList(), // Denne er her bare for konsistens med gamle testdata
                            beloep = ZERO,
                            ekstra = emptySet(),
                            kapasitet = scratchpad.kapasitetStyring.snapshot(content.periode),
                            satsType = Satstype.DAG, // TODO: Bare AAP
                            sats = linje.sats,
                            // oppdragslinjekjedeId = linje.oppdragslinjekjedeId,
                            kodeKlasse = LinjeKlassekode.Ytelse(linje.ytelseKlassekode),
                        )
                    scratchpad.beregninger
                        .getOrPut(content.periode) { mutableListOf() }
                        .add(ytelseBeregning)
                    val tidligereUtbetaltLinjer =
                        beregnTidligereUtbetalt(
                            relaterteBeregninger = content.relaterteBeregninger,
                            periode = content.periode,
                            oppdragId = content.oppdragId,
                            kodeKlasse = LinjeKlassekode.Ytelse(linje.ytelseKlassekode),
                        )
                    scratchpad.erEtterbetaling[content.periode] = tidligereUtbetaltLinjer.isNotEmpty()
                    tidligereUtbetaltLinjer.forEach { linje ->
                        scratchpad.beregninger
                            .getOrPut(content.periode) { mutableListOf() }
                            .add(linje)

                        // Reduce restKapasitet by the deducted amount (linje.sum is negative)
                        val deduction = linje.sum.negate()
                        if (deduction > ZERO) {
                            val hverdager = content.periode.hverdager
                            val currentKapasitetMap = scratchpad.kapasitetStyring.current()
                            val currentKapasitet = hverdager.map { currentKapasitetMap[it] ?: ZERO }
                            val skalarKapasitet: BigDecimal = currentKapasitet.sumOf { it }
                            val cappedDeduction = deduction.min(skalarKapasitet)
                            if (cappedDeduction < deduction) {
                                val ekstraInfo =
                                    TekstEkstraInfo(
                                        grunn = Reasons.KREVER_TILBAKEKREVING,
                                        verdier =
                                            mapOf(
                                                "oppdrag" verdi content.oppdragId.id,
                                                "periode" verdi delperiode,
                                                "utbetalt" verdi deduction,
                                                "ytelse" verdi skalarKapasitet,
                                            ),
                                    )
                                logger.warn(ekstraInfo.toString())
                                scratchpad.ekstraInfo.add(ekstraInfo)
                            }
                            scratchpad.kapasitetStyring.applyTidligereUtbetalt(content.periode, cappedDeduction)
                        }
                    }
                }
            }
        }
        return kontekst
    }

    internal fun beregnTidligereUtbetalt(
        relaterteBeregninger: List<Beregning>,
        periode: DatoIntervall,
        oppdragId: OppdragId,
        kodeKlasse: LinjeKlassekode,
    ): List<Delberegningslinje> =
        relaterteBeregninger.flatMap { beregning ->
            beregning.delberegning
                /* TODO: Her er det som rusker i dagens modell enda - bare ordrelinjer/kjedebiter med
                   riktig klassekode ift ytelsen vi motregner mot skal tas med.
                   Modellen må endres før det er mulig, eller Steinar må godkjenne denne implementasjonen.
                 */
                .filter { it.datoIntervall.overlaps(periode) && it.oppdragId == oppdragId }
                .flatMap { delberegning ->
                    delberegning.linjer
                        .filter { it.type == DelberegningType.YTELSE && it.kodeKlasse == kodeKlasse }
                        .map { ytelseLinje ->
                            val proratert = prorater(ytelseLinje.sum, delberegning.datoIntervall, periode)
                            Delberegningslinje(
                                type = DelberegningType.TIDLIGERE_UTBETALT,
                                dagsbeloep = emptyList(),
                                beloep = -proratert,
                                ekstra =
                                    setOf(
                                        TekstEkstraInfo(
                                            grunn = Reasons.TIDLIGERE_UTBETALT,
                                            verdier =
                                                mapOf(
                                                    "beregningId" verdi (beregning.id?.id ?: "ukjent"),
                                                    "overfoertDato" verdi (beregning.overfoeres ?: "ikke satt"),
                                                ),
                                        ),
                                    ),
                            )
                        }
                }
        }

    /**
     * Proraterer (visstnok et vanlig finansbegrep)
     * et beløp fra en kildeperiode til en målperiode basert på hverdager.
     *
     * Hvis kildeperioden er helt innenfor målet, returneres hele beløpet.
     * Ellers returneres den proporsjonale andelen for de overlappende hverdagene,
     * med tapsfri heltallsdivisjon som sikrer at oppsplittingene summerer til originalbeløpet.
     */
    internal fun prorater(
        amount: BigDecimal,
        sourcePeriode: DatoIntervall,
        targetPeriode: DatoIntervall,
    ): BigDecimal {
        val sourceHverdager = sourcePeriode.hverdager
        val overlapIndices = sourceHverdager.indices.filter { targetPeriode.contains(sourceHverdager[it]) }

        return BigDecimalUtils.prorater(amount, sourceHverdager.size, overlapIndices)
    }
}

private fun Ytelselinje.beloepForDag(dato: LocalDate): Dagbeloep =
    if (dato.isWeekday()) {
        Dagbeloep(dato = dato, beloep = sats)
    } else {
        Dagbeloep(dato = dato, beloep = ZERO)
    }
