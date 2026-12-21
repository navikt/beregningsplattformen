package libs.beregning.beregningsmotor

import java.math.BigDecimal
import java.math.BigDecimal.ZERO
import java.math.RoundingMode
import java.util.PriorityQueue

import libs.beregning.EkstraInfo
import libs.beregning.EkstraInfoDsl.verdi
import libs.beregning.TekstEkstraInfo
import libs.beregning.fordeler.BeregningsScratchpad
import libs.beregning.fordeler.OppdragDelperiode
import libs.beregning.intRound
import libs.beregning.skatt.SkattTabellDagerPeriode
import libs.beregning.skatt.TabellkortPeriodetype
import libs.beregning.util.roundToInt
import libs.tid.Periode.LukketPeriode
import libs.domene.skattekort.Forskuddstrekk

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

    fun tilSkattTabellDagerPerioder(): List<SkattTabellDagerPeriode> =
        when (tabellkortPeriodetype()) {
            TabellkortPeriodetype.VERDIBEREGNET -> tilVerdiberegnetSkattTabellDagerPerioder()
            TabellkortPeriodetype.KALENDERBEREGNET -> listOf(tilSkattTabellDagerPeriode())
        }

    private fun tilVerdiberegnetSkattTabellDagerPerioder(): List<SkattTabellDagerPeriode> {
        val vedtakssats = delperiode.ytelselinjer.sumOf { it.vedtakssats ?: ZERO }
        val bruttoYtelse = delperiode.ytelselinjer.sumOf { it.sats }.stripTrailingZeros()
        val hverdager = delperiode.periode.hverdager
        return listOf(
            SkattTabellDagerPeriode(
                bruttoYtelse = hverdager.sumOf { bruttoYtelse },
                vedtakssats = vedtakssats,
                antallKalenderdager = hverdager.size, // TODO: Hvorfor er disse like?
                antallArbeidsdager = hverdager.size,
            ),
        )
    }

    fun tilSkattTabellDagerPeriode(): SkattTabellDagerPeriode {
        val hverdager = delperiode.periode.hverdager
        val sumArbeidsdagSatser = delperiode.ytelselinjer.sumOf { it.vedtakssats ?: ZERO }

        return hverdager.let { arbeidsdager ->
            SkattTabellDagerPeriode(
                bruttoYtelse = skatteGrunnlag,
                vedtakssats = if (arbeidsdager.isEmpty()) ZERO else sumArbeidsdagSatser.divide(BigDecimal(arbeidsdager.size), 10, RoundingMode.HALF_UP),
                antallKalenderdager = delperiode.periode.dager.size,
                antallArbeidsdager = arbeidsdager.size,
            )
        }
    }
}

interface Dagsum {
    val periode: LukketPeriode
    val fom get() = periode.fom
    val tom get() = periode.tom

    fun overlapperMed(andre: Dagsum) = periode.overlapperMed(andre.periode)

    fun dager() = periode.dager()

    fun ukedager() = periode.ukedager()

    data class KalenderBeregnetDagsum(
        override val periode: LukketPeriode,
    ) : Dagsum {
        override fun toString(): String = "KalenderBeregnet[ $periode, dager = ${periode.dager()}]"
    }

    data class VerdiBeregnetDagsum(
        override val periode: LukketPeriode,
        val sats: BigDecimal,
        val vedtakssats: BigDecimal,
    ) : Dagsum {
        constructor(periode: LukketPeriode, sats: Int, vedtakssats: Int) : this(periode, sats.toBigDecimal(), vedtakssats.toBigDecimal())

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
                    KalenderBeregnetDagsum(t.delperiode.periode.tilLukketPeriode())

                TabellkortPeriodetype.VERDIBEREGNET ->
                    VerdiBeregnetDagsum(t.delperiode.periode.tilLukketPeriode(), t.delperiode.ytelselinjer.sumOf { it.sats }, t.delperiode.ytelselinjer.sumOf { it.vedtakssats ?: BigDecimal.ZERO })
            }

        fun beregnTabellkortDager(perioder: List<Dagsum>): Int {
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
                    current = KalenderBeregnetDagsum(current.periode.omsluttende(del.periode) as LukketPeriode)
                    continue
                }

                if (current is KalenderBeregnetDagsum && del is VerdiBeregnetDagsum) {
                    if (current.periode.fom.isBefore(del.fom)) {
                        resultat.add(KalenderBeregnetDagsum(LukketPeriode(current.fom, del.fom.minusDays(1))))
                        if (current.tom.isAfter(del.tom)) {
                            sorted.add(KalenderBeregnetDagsum(LukketPeriode(del.tom.plusDays(1), current.tom)))
                        }
                        current = del
                        continue
                    } else {
                        if (del.tom.isAfter(current.tom)) {
                            sorted.add(KalenderBeregnetDagsum(LukketPeriode(current.tom.plusDays(1), del.tom)))
                        } else if (current.tom.isAfter(del.tom)) {
                            sorted.add(KalenderBeregnetDagsum(LukketPeriode(del.tom.plusDays(1), current.tom)))
                        }
                        current = del
                        continue
                    }
                }
                if (current is VerdiBeregnetDagsum && del is KalenderBeregnetDagsum) {
                    if (del.tom.isAfter(current.tom)) {
                        sorted.add(KalenderBeregnetDagsum(LukketPeriode(current.tom.plusDays(1), del.tom)))
                    }
                    continue
                }
                if (current is VerdiBeregnetDagsum && del is VerdiBeregnetDagsum) {
                    if (del.fom.isAfter(current.fom)) {
                        resultat.add(VerdiBeregnetDagsum(LukketPeriode(current.fom, del.fom.minusDays(1)), current.sats, current.vedtakssats))

                        if (current.tom.isBefore(del.tom)) {
                            sorted.add(VerdiBeregnetDagsum(LukketPeriode(current.tom.plusDays(1), del.tom), del.sats, del.vedtakssats))
                            current = VerdiBeregnetDagsum(LukketPeriode(del.fom, current.tom), current.sats + del.sats, current.vedtakssats + del.vedtakssats)
                        } else if (current.tom.isAfter(del.tom)) {
                            sorted.add(VerdiBeregnetDagsum(LukketPeriode(del.tom.plusDays(1), current.tom), current.sats, current.vedtakssats))
                            current = VerdiBeregnetDagsum(LukketPeriode(del.fom, del.tom), current.sats + del.sats, current.vedtakssats + del.vedtakssats)
                        } else {
                            current = VerdiBeregnetDagsum(LukketPeriode(del.fom, del.tom), current.sats + del.sats, current.vedtakssats + del.vedtakssats)
                        }
                        continue
                    } else {
                        if (current.tom.isBefore(del.tom)) {
                            sorted.add(VerdiBeregnetDagsum(LukketPeriode(current.tom.plusDays(1), del.tom), del.sats, del.vedtakssats))
                            current = VerdiBeregnetDagsum(LukketPeriode(del.fom, current.tom), current.sats + del.sats, current.vedtakssats + del.vedtakssats)
                        } else if (current.tom.isAfter(del.tom)) {
                            sorted.add(VerdiBeregnetDagsum(LukketPeriode(del.tom.plusDays(1), current.tom), current.sats, current.vedtakssats))
                            current = VerdiBeregnetDagsum(LukketPeriode(del.fom, del.tom), current.sats + del.sats, current.vedtakssats + del.vedtakssats)
                        } else {
                            current = VerdiBeregnetDagsum(LukketPeriode(del.fom, del.tom), current.sats + del.sats, current.vedtakssats + del.vedtakssats)
                        }
                        continue
                    }
                }
            }
            resultat.add(current)

            val verdiBeregnet = resultat.filterIsInstance<VerdiBeregnetDagsum>()
            val kalenderBeregnet = resultat.filterIsInstance<KalenderBeregnetDagsum>()

            println("*** verdiBeregnet " + verdiBeregnet)
            println("*** kalenderBeregnet " + kalenderBeregnet)

            return kalenderBeregnet.sumOf { it.dager() } +
                (verdiBeregnet.sumOf { vb -> (vb.sats * vb.ukedager().toBigDecimal()).divide(vb.vedtakssats, 10, RoundingMode.HALF_UP) }).verdiBeregnetDager()
        }
    }
}

fun BigDecimal.verdiBeregnetDager(): Int = if (this.compareTo(BigDecimal("4.5")) < 0) roundToInt() else (multiply(BigDecimal("1.4"))).intRound().toInt()

internal fun List<TabellkortPeriode>.beregnTabellkortDager(): Int = Dagsum.beregnTabellkortDager(this.map(Dagsum::fromTabellkortPeriode))

internal fun List<TabellkortPeriode>.samleEkstraInfo(): List<TekstEkstraInfo> =
    groupBy { it.tabellkortPeriodetype() }
        .values
        .fold(emptyList()) { totalEkstraInfo, perioder ->
            val periodetype = perioder.first().tabellkortPeriodetype()
            val perioderForBeregning = perioder.flatMap { it.tilSkattTabellDagerPerioder() }

            when (periodetype) {
                TabellkortPeriodetype.VERDIBEREGNET -> {
                    val partitioner = perioderForBeregning.groupBy { it.vedtakssats.stripTrailingZeros() }.values
                    val partitionEkstraInfo =
                        partitioner.map { partition ->
                            partition.tilVerdiberegnetPartiInfo()
                        }
                    val dager = partitioner.sumOf { partition -> TabellkortPeriodetype.VERDIBEREGNET.beregnAntallDager(partition) }
                    (totalEkstraInfo + partitionEkstraInfo)
                }

                TabellkortPeriodetype.KALENDERBEREGNET -> {
                    val dager = periodetype.beregnAntallDager(perioderForBeregning)
                    totalEkstraInfo
                }
            }
        }

internal fun List<SkattTabellDagerPeriode>.tilVerdiberegnetPartiInfo(): TekstEkstraInfo {
    val totalArbeidsdager = sumOf { it.antallArbeidsdager }
    require(totalArbeidsdager > 0) { "Kan ikke beregne verdiberegnet partiinformasjon uten arbeidsdager" }
    val bruttoYtelse = sumOf { it.bruttoYtelse }
    val vedtakssats =
        sumOf { it.vedtakssats * BigDecimal(it.antallArbeidsdager) }
            .divide(BigDecimal(totalArbeidsdager), 10, RoundingMode.HALF_UP)
            .stripTrailingZeros()
    val skattedager = TabellkortPeriodetype.VERDIBEREGNET.beregnAntallDager(this)

    return TekstEkstraInfo(
        grunn = EkstraInfo.Reasons.SKATT_TABELL_VERDIBEREGNET_PARTISJON,
        verdier =
            mapOf(
                "bruttoYtelse" verdi bruttoYtelse,
                "vedtakssats" verdi vedtakssats,
                "arbeidsdager" verdi totalArbeidsdager,
                "skattedager" verdi skattedager,
            ),
    )
}
