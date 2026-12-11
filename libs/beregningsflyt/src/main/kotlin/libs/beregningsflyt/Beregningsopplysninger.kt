package libs.beregningsflyt

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.Month
import java.time.Month.DECEMBER
import java.time.Month.JANUARY
import java.time.Year
import java.time.YearMonth

import kotlin.collections.contains
import kotlin.collections.map

import domene.skattekort.Skattekort
import libs.beregning.Beregning
import libs.beregning.DatoIntervall
import libs.beregning.DelberegningType.YTELSE
import libs.beregning.oppdrag.OppdragId
import libs.beregning.trekk.SatsType
import libs.beregning.trekk.Trekkperiode
import libs.beregning.trekk.Trekkvedtak
import libs.oppdrag.Opplysninger
import libs.tid.Periode
import libs.tid.Tidslinje
import libs.tid.til

internal data class Trekkperiodedel(
    val måned: Month?,
    val trekkperiode: Trekkperiode,
)

internal sealed interface Skatteregel {
    object ManglerSkattekort : Skatteregel

    data class BrukSkattekort(
        val skattekort: Skattekort,
    ) : Skatteregel
}

internal data class Beregningsopplysninger(
    val oppdragopplysninger: Map<Oppdragsidentifikator, List<Opplysninger>>,
    @Deprecated("Denne bør fjernes når vi får innført og tatt i bruk rett skatteoppdeling")
    private val desemberJanuarSplit: Any? = null,
    private val år: Year,
    val tidligereYtelsesberegninger: List<Beregning> = emptyList(),
    private val trekkperiodedel: List<Trekkperiodedel> = emptyList(),
    val skatteregel: Skatteregel = Skatteregel.ManglerSkattekort,
)

internal fun beregningstidslinje(
    beregningsperiode: Periode.LukketPeriode,
    tidslinje: Tidslinje<Map<Oppdragsidentifikator, List<Opplysninger>>>,
    beregningstidspunkt: LocalDateTime,
    trekk: List<Trekkvedtak>,
    relaterteBeregninger: List<Beregning>,
    skattekort: Skattekort?,
): Tidslinje<Beregningsopplysninger> =
    tidslinje
        .begrensetTil(beregningsperiode)
        .leftJoin(årsoppdeling(beregningsperiode)) { _, oppdragsopplysninger, år ->
            Beregningsopplysninger(oppdragsopplysninger, år = checkNotNull(år))
        }.leftJoin(trekktidslinje(trekk, beregningsperiode)) { _, beregningsopplysnigner, trekkperiodedeler ->
            beregningsopplysnigner.copy(trekkperiodedel = trekkperiodedeler ?: emptyList())
        }.leftJoin(tidligereYtelsesberegninger(relaterteBeregninger)) { _, beregningsopplysninger, tidligereYtelsesberegnigner ->
            beregningsopplysninger.copy(tidligereYtelsesberegninger = tidligereYtelsesberegnigner ?: emptyList())
        }.leftJoin(desemberJanuarSplit(beregningstidspunkt)) { _, beregningsopplysninger, desemberJanuarSplit ->
            beregningsopplysninger.copy(desemberJanuarSplit = desemberJanuarSplit ?: Any())
        }.leftJoin(skattekortSplit(beregningstidspunkt, beregningsperiode, skattekort)) { _, beregningsopplysninger, skatteregel ->
            beregningsopplysninger.copy(skatteregel = checkNotNull(skatteregel))
        }

private fun trekktidslinje(
    trekk: List<Trekkvedtak>,
    beregningsperiode: Periode.LukketPeriode,
): Tidslinje<List<Trekkperiodedel>> {
    val tidslinjePerTrekkvedtak =
        trekk.map { trekkvedtak ->
            val builder = Tidslinje.Builder<Trekkperiodedel>()
            trekkvedtak.trekkperioder.forEach trekkperiode@{ trekkperiode ->
                val periode = trekkperiode.periode.somLukketPeriode(beregningsperiode.tom) ?: return@trekkperiode
                if (trekkperiode.satstype == SatsType.M) {
                    periode.delOppVedNyMåned().forEach { månedDel ->
                        builder.periode(månedDel, Trekkperiodedel(månedDel.start.month, trekkperiode))
                    }
                } else {
                    builder.periode(periode, Trekkperiodedel(null, trekkperiode))
                }
            }
            builder.build()
        }

    return tidslinjePerTrekkvedtak.fold(Tidslinje.Builder<List<Trekkperiodedel>>().build()) { samletTidslinje, tidslinjeForEtTrekkvedtak ->
        samletTidslinje.fullJoin(tidslinjeForEtTrekkvedtak) { _, eksiterenede, ny ->
            eksiterenede.orEmpty() + listOfNotNull(ny)
        }
    }
}

private fun tidligereYtelsesberegninger(relaterteBeregninger: List<Beregning>): Tidslinje<List<Beregning>> {
    val oppdragIderSomBeregnesNå = setOf(OppdragId(0L)) // TODO: Må bli input

    val tidligereYtelsesberegninger =
        relaterteBeregninger
            .filter { it.delberegning.any { delberegning -> delberegning.oppdragId in oppdragIderSomBeregnesNå } }
            .filter { it.delberegning.any { delberegning -> delberegning.linjer.any { linje -> linje.type == YTELSE } } }

    val delberegningsperioder =
        tidligereYtelsesberegninger
            .flatMap { it.delberegning.map { delberegning -> delberegning.datoIntervall } }
            .toSet()

    return delberegningsperioder
        .fold(Tidslinje.Builder<List<Beregning>>()) { builder, periode ->
            val overlappendeBeregninger =
                tidligereYtelsesberegninger.mapNotNull { beregning ->
                    val overlapp = beregning.delberegning.filter { it.datoIntervall.overlaps(periode) }
                    if (overlapp.isEmpty()) {
                        null
                    } else {
                        beregning.copy(delberegning = overlapp)
                    }
                }
            builder.periode(periode.fom til periode.tom!!, overlappendeBeregninger)
        }.build()
}

@Deprecated("Denne bør fjernes når vi får innført og tatt i bruk rett skatteoppdeling")
private fun desemberJanuarSplit(beregningsDato: LocalDateTime) =
    Tidslinje
        .Builder<Any>()
        // Om perioden inneholder desember i fjor er det viktig at den perioden blir splittet opp
        .periode(LocalDate.of(beregningsDato.year - 1, DECEMBER, 1) til LocalDate.of(beregningsDato.year - 1, DECEMBER, 31), Any())
        // Om januar inneholder januar i år er det viktig at den perioden blir splittet opp
        .periode(LocalDate.of(beregningsDato.year, JANUARY, 1) til LocalDate.of(beregningsDato.year, JANUARY, 31), Any())
        .build()

private val Skattekort.aar get() =
    LocalDate.of(inntektsaar, JANUARY, 1) til LocalDate.of(inntektsaar, DECEMBER, 31)

private fun Skattekort.gjelderAnnetInntektsaar(beregningstidspunkt: LocalDateTime) = Year.of(beregningstidspunkt.year) != aar

private fun skattekortSplit(
    beregningstidspunkt: LocalDateTime,
    beregningsperiode: Periode.LukketPeriode,
    skattekort: Skattekort?,
): Tidslinje<Skatteregel> {
    // Vi tar utgangspunkt i at vi mangler skattekort for hele beregningsperioden
    val manglerSkattekort =
        Tidslinje
            .Builder<Skatteregel>()
            .periode(beregningsperiode, Skatteregel.ManglerSkattekort)
            .build()

    // Om vi ikke har noe skattekort er jo saken 🥩
    if (skattekort == null) return manglerSkattekort

    // Om vi har skattekort for et annet år kan det kun brukes for den delen som eventuelt overlapper med det året
    if (skattekort.gjelderAnnetInntektsaar(beregningstidspunkt)) {
        val inntektsaaret =
            Tidslinje
                .Builder<Skatteregel>()
                .periode(skattekort.aar, Skatteregel.BrukSkattekort(skattekort))
                .build()
        return manglerSkattekort.leftJoin(inntektsaaret) { _, manglerSkattekort, brukSkattekort ->
            brukSkattekort ?: manglerSkattekort
        }
    }

    // Vi sitter med årets skattekort, og kan bruke det for hele beregningsperioden
    return Tidslinje
        .Builder<Skatteregel>()
        .periode(beregningsperiode, Skatteregel.BrukSkattekort(skattekort))
        .build()
}

// Oppdeling av beregningsperioden i år er viktig for å kunne beregne skatt korrekt for å vite hva slags skatt som skal legges til grunn.
private fun årsoppdeling(beregningsperiode: Periode.LukketPeriode): Tidslinje<Year> {
    val år = (beregningsperiode.fom.year..beregningsperiode.tom.year).map { Year.of(it) }
    return år
        .fold(Tidslinje.Builder<Year>()) { builder, year ->
            builder.periode(Periode.LukketPeriode(LocalDate.of(year.value, JANUARY, 1), LocalDate.of(year.value, DECEMBER, 31)), year)
        }.build()
}

private fun DatoIntervall.somLukketPeriode(maksTilOgMed: LocalDate): Periode.LukketPeriode? {
    if (fom > maksTilOgMed) return null
    return when (val tilOgMed = tom) {
        null -> Periode.LukketPeriode(fom, maksTilOgMed)
        else -> Periode.LukketPeriode(fom, minOf(tilOgMed, maksTilOgMed))
    }
}

private fun Periode.LukketPeriode.delOppVedNyMåned(): List<Periode.LukketPeriode> =
    generateSequence(YearMonth.from(fom)) { it.plusMonths(1) }
        .takeWhile { it <= YearMonth.from(tom) }
        .map { måned -> maxOf(måned.atDay(1), fom) til minOf(måned.atEndOfMonth(), tom) }
        .toList()
