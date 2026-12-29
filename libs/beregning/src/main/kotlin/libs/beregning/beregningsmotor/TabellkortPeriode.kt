package libs.beregning.beregningsmotor

import java.math.BigDecimal
import java.math.RoundingMode
import java.util.PriorityQueue

import libs.beregning.EkstraInfo
import libs.beregning.EkstraInfoDsl.verdi
import libs.beregning.TekstEkstraInfo
import libs.beregning.fordeler.BeregningsScratchpad
import libs.beregning.fordeler.OppdragDelperiode
import libs.beregning.intRound
import libs.beregning.skatt.TabellkortPeriodetype
import libs.beregning.util.roundToInt
import libs.domene.skattekort.Forskuddstrekk
import libs.tid.Periode.LukketPeriode

internal data class TabellkortPeriode(
    val delperiode: OppdragDelperiode,
    val scratchpad: BeregningsScratchpad,
    val skatteGrunnlag: BigDecimal,
    val forskuddstrekk: Forskuddstrekk,
) {
    fun tabellkortPeriodetype() =
        delperiode
            .fagomraade
            .tabellkortPeriodetype
}

internal interface Dagsum {
    val periode: LukketPeriode
    val kilder: List<TabellkortPeriode>

    val fom get() = periode.fom
    val tom get() = periode.tom

    fun dager() = periode.dager()

    fun ukedager() = periode.ukedager()

    data class BeregnedeDager(
        val kalenderDagerGrunnlag: List<KalenderBeregnetDagsum>,
        val verdiDagerGrunnlag: List<VerdiBeregnetDagsum>,
    ) {
        val kalenderDager get() = kalenderDagerGrunnlag.sumOf { it.dager() }

        // TODO: Denne implementasjonen er upresis, men ment å være lik Oppdrag Z
        fun totalAntallDager(): Int =
            verdiDagerGrunnlag
                .sumOf { it.verdiDager() }
                .verdiBeregnetDager() + kalenderDager

        fun ekstraInfo() {
            val faktor = if (verdiDagerGrunnlag.sumOf { it.verdiDager() } >= BigDecimal("4.5")) BigDecimal("1.4") else BigDecimal.ONE
            (kalenderDagerGrunnlag + verdiDagerGrunnlag).sortedBy { it.fom }.forEach { dagsum ->
                val ekstraInfo =
                    when (dagsum) {
                        is KalenderBeregnetDagsum ->
                            TekstEkstraInfo(
                                grunn = EkstraInfo.Reasons.SKATT_TABELL_KALENDERBEREGNET_PERIODE,
                                verdier =
                                    mapOf(
                                        "fom" verdi dagsum.fom,
                                        "tom" verdi dagsum.tom,
                                        "kalenderdager" verdi dagsum.dager(),
                                    ),
                            )

                        is VerdiBeregnetDagsum -> {
                            val dagerGrunnlag = dagsum.verdiDager()
                            val skattedager = (dagerGrunnlag * faktor).setScale(2, RoundingMode.HALF_UP)
                            TekstEkstraInfo(
                                grunn = EkstraInfo.Reasons.SKATT_TABELL_VERDIBEREGNET_PERIODE,
                                verdier =
                                    mapOf(
                                        "bruttoYtelse" verdi (dagsum.sats * dagsum.ukedager().toBigDecimal()),
                                        "vedtakssats" verdi dagsum.vedtakssats,
                                        "arbeidsdager" verdi dagsum.ukedager(),
                                        "skattedager" verdi if (skattedager.remainder(BigDecimal.ONE).signum() == 0) skattedager.setScale(0) else skattedager,
                                        "dagerGrunnlag" verdi dagerGrunnlag.setScale(2, RoundingMode.HALF_UP),
                                    ),
                            )
                        }

                        else -> error("Ukjent dagsumtype: ${dagsum::class.simpleName}")
                    }
                dagsum.kilder.forEach { kilde -> kilde.scratchpad.ekstraInfo.add(ekstraInfo) }
            }
        }

        private fun VerdiBeregnetDagsum.verdiDager(): BigDecimal = (sats * ukedager().toBigDecimal()).divide(vedtakssats, 10, RoundingMode.HALF_UP)
    }

    data class KalenderBeregnetDagsum(
        override val periode: LukketPeriode,
        override val kilder: List<TabellkortPeriode>,
    ) : Dagsum {
        override fun toString(): String = "KalenderBeregnet[ $periode, dager = ${periode.dager()}]"
    }

    data class VerdiBeregnetDagsum(
        override val periode: LukketPeriode,
        override val kilder: List<TabellkortPeriode>,
        val sats: BigDecimal,
        val vedtakssats: BigDecimal,
    ) : Dagsum {
        constructor(periode: LukketPeriode, sats: Int, vedtakssats: Int) : this(periode, listOf(), sats.toBigDecimal(), vedtakssats.toBigDecimal())

        override fun toString(): String {
            val intSats = sats.roundToInt()
            val intVedtakssats = vedtakssats.roundToInt()
            return "VerdiBeregnet[ $periode, ($intSats * ${periode.ukedager()}) / $intVedtakssats = ${(intSats * periode.ukedager() / intVedtakssats.toDouble())} ]"
        }
    }

    companion object {
        internal fun fromTabellkortPeriode(t: TabellkortPeriode): Dagsum =
            when (t.tabellkortPeriodetype()) {
                TabellkortPeriodetype.KALENDERBEREGNET ->
                    KalenderBeregnetDagsum(t.delperiode.periode.tilLukketPeriode(), listOf(t))

                TabellkortPeriodetype.VERDIBEREGNET ->
                    VerdiBeregnetDagsum(
                        t.delperiode.periode.tilLukketPeriode(),
                        listOf(t),
                        t.delperiode.ytelselinjer.sumOf { it.sats },
                        t.delperiode.ytelselinjer.sumOf {
                            it.vedtakssats
                                ?: BigDecimal.ZERO
                        },
                    )
            }

        fun beregnTabellkortDager(perioder: List<Dagsum>): BeregnedeDager {
            val sorted = PriorityQueue(compareBy<Dagsum> { it.periode.fom }).apply { addAll(perioder) }
            val resultat = mutableListOf<Dagsum>()
            var current = sorted.poll()

            while (sorted.isNotEmpty()) {
                val del = sorted.poll()

                val overlapper = current.periode.overlapperMed(del.periode)
                if (!overlapper) {
                    resultat.add(current)
                    current = del
                    continue
                }

                if (current is KalenderBeregnetDagsum && del is KalenderBeregnetDagsum) {
                    if (current.fom.isBefore(del.fom)) {
                        resultat.add(current.copy(periode = LukketPeriode(current.fom, del.fom.minusDays(1))))
                    }
                    val overlappTom = minOf(current.tom, del.tom)
                    if (current.tom.isAfter(overlappTom)) {
                        sorted.add(current.copy(periode = LukketPeriode(overlappTom.plusDays(1), current.tom)))
                    }
                    if (del.tom.isAfter(overlappTom)) {
                        sorted.add(del.copy(periode = LukketPeriode(overlappTom.plusDays(1), del.tom)))
                    }
                    current = KalenderBeregnetDagsum(LukketPeriode(del.fom, overlappTom), current.kilder + del.kilder)
                    continue
                }

                if (current is KalenderBeregnetDagsum && del is VerdiBeregnetDagsum) {
                    if (current.periode.fom.isBefore(del.fom)) {
                        resultat.add(KalenderBeregnetDagsum(LukketPeriode(current.fom, del.fom.minusDays(1)), current.kilder))
                    }
                    if (current.tom.isAfter(del.tom)) {
                        sorted.add(KalenderBeregnetDagsum(LukketPeriode(del.tom.plusDays(1), current.tom), current.kilder))
                    }
                    current = del
                    continue
                }
                if (current is VerdiBeregnetDagsum && del is KalenderBeregnetDagsum) {
                    if (del.tom.isAfter(current.tom)) {
                        sorted.add(KalenderBeregnetDagsum(LukketPeriode(current.tom.plusDays(1), del.tom), del.kilder))
                    }
                    continue
                }
                if (current is VerdiBeregnetDagsum && del is VerdiBeregnetDagsum) {
                    if (del.fom.isAfter(current.fom)) {
                        resultat.add(VerdiBeregnetDagsum(LukketPeriode(current.fom, del.fom.minusDays(1)), current.kilder, current.sats, current.vedtakssats))

                        if (current.tom.isBefore(del.tom)) {
                            sorted.add(VerdiBeregnetDagsum(LukketPeriode(current.tom.plusDays(1), del.tom), del.kilder, del.sats, del.vedtakssats))
                            current = VerdiBeregnetDagsum(LukketPeriode(del.fom, current.tom), current.kilder + del.kilder, current.sats + del.sats, current.vedtakssats + del.vedtakssats)
                        } else if (current.tom.isAfter(del.tom)) {
                            sorted.add(VerdiBeregnetDagsum(LukketPeriode(del.tom.plusDays(1), current.tom), current.kilder, current.sats, current.vedtakssats))
                            current = VerdiBeregnetDagsum(LukketPeriode(del.fom, del.tom), current.kilder + del.kilder, current.sats + del.sats, current.vedtakssats + del.vedtakssats)
                        } else {
                            current = VerdiBeregnetDagsum(LukketPeriode(del.fom, del.tom), current.kilder + del.kilder, current.sats + del.sats, current.vedtakssats + del.vedtakssats)
                        }
                        continue
                    } else {
                        if (current.tom.isBefore(del.tom)) {
                            sorted.add(VerdiBeregnetDagsum(LukketPeriode(current.tom.plusDays(1), del.tom), del.kilder, del.sats, del.vedtakssats))
                            current = VerdiBeregnetDagsum(LukketPeriode(del.fom, current.tom), current.kilder + del.kilder, current.sats + del.sats, current.vedtakssats + del.vedtakssats)
                        } else if (current.tom.isAfter(del.tom)) {
                            sorted.add(VerdiBeregnetDagsum(LukketPeriode(del.tom.plusDays(1), current.tom), current.kilder, current.sats, current.vedtakssats))
                            current = VerdiBeregnetDagsum(LukketPeriode(del.fom, del.tom), current.kilder + del.kilder, current.sats + del.sats, current.vedtakssats + del.vedtakssats)
                        } else {
                            current = VerdiBeregnetDagsum(LukketPeriode(del.fom, del.tom), current.kilder + del.kilder, current.sats + del.sats, current.vedtakssats + del.vedtakssats)
                        }
                        continue
                    }
                }
            }
            resultat.add(current)

            val verdiBeregnet = resultat.filterIsInstance<VerdiBeregnetDagsum>()
            val kalenderBeregnet = resultat.filterIsInstance<KalenderBeregnetDagsum>()

            return BeregnedeDager(
                kalenderBeregnet,
                verdiBeregnet,
            )
        }
    }
}

fun BigDecimal.verdiBeregnetDager(): Int = if (this.compareTo(BigDecimal("4.5")) < 0) roundToInt() else (multiply(BigDecimal("1.4"))).intRound().toInt()

internal fun List<TabellkortPeriode>.beregnTabellkortDager(): Dagsum.BeregnedeDager = Dagsum.beregnTabellkortDager(this.map(Dagsum::fromTabellkortPeriode))
