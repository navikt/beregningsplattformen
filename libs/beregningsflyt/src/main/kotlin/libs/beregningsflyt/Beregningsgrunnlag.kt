package libs.beregningsflyt

import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalDateTime

import libs.beregning.Beregning
import libs.beregning.fordeler.SkatteKontekst
import libs.beregning.trekk.Trekkvedtak
import libs.oppdrag.Oppdragstidslinje
import libs.tid.Periode

data class Beregningsgrunnlag(
    val beregningsperiode: Periode.LukketPeriode,
    val oppdragstidslinje: Oppdragstidslinje,
    val skatteKontekst: SkatteKontekst,
    val trekkVedtak: List<Trekkvedtak>,
    val beregningstidspunkt: LocalDateTime = LocalDateTime.now(),
    val overføres: LocalDate,
    val relaterteBeregninger: List<Beregning>,
    val tilgjengeligFrikortbeløp: BigDecimal?, // TODO: Lage en beløpsklasse istedenfor å bruke BigDecimal direkte - og hvorfor er det ikke en del av skatteKonteksten?
)
