package no.nav.utbetaling.beregning.trekk

import java.math.BigDecimal

import no.nav.utbetaling.beregning.trekk.domain.SatsType
import no.nav.utbetaling.beregning.trekk.domain.Trekkstatus
import no.nav.utbetaling.beregning.trekk.dto.Fagomraade
import no.nav.utbetaling.beregning.trekk.dto.Fagomraader
import no.nav.utbetaling.beregning.trekk.dto.Periode
import no.nav.utbetaling.beregning.trekk.dto.Perioder
import no.nav.utbetaling.beregning.trekk.dto.Trekk

internal data class ValidertTrekk(
    val trekk: Trekk,
    val satstype: SatsType,
)

internal fun Trekk.valider(): ValidertTrekk {
    requireNotNull(trekkvedtakId) { "Ekstern trekk-ID mangler" }
    require(kodeTrekktype.isNotBlank() && debitorId.isNotBlank() && brukerId.isNotBlank()) { "Obligatoriske vedtaksfelt er tomme" }
    require(kodeTrekkAlternativ.length == 4) { "Trekkalternativ må ha fire tegn" }
    require(kodeTrekkAlternativ.take(3).isNotBlank()) { "Prefikset i trekkalternativet mangler" }
    val satstype = SatsType.entries.singleOrNull { it.name == kodeTrekkAlternativ.takeLast(1).uppercase() }
    requireNotNull(satstype) { "Ugyldig satstype i trekkalternativet" }
    val status =
        trekkstatus?.uppercase()?.let { verdi ->
            Trekkstatus.entries.singleOrNull { it.name == verdi } ?: throw IllegalArgumentException("Ugyldig trekkstatus")
        } ?: Trekkstatus.LOPE
    require(perioder.periode.distinctBy { it.periodeFomDato }.size == perioder.periode.size) { "Flere trekkperioder har samme startdato" }
    require(fagomraader.fagomraade.distinctBy { it.kodeFagomraade }.size == fagomraader.fagomraade.size) { "Flere fagområder har samme kode" }
    val normalisertePerioder = perioder.periode.map { it.valider() }
    val normaliserteFagomraader = fagomraader.fagomraade.map { it.valider() }
    return ValidertTrekk(
        copy(
            belopSaldo = belopSaldo?.medToDesimaler(),
            trekkstatus = status.name,
            kodeTrekkAlternativ = kodeTrekkAlternativ.dropLast(1) + satstype.name,
            perioder = Perioder(normalisertePerioder),
            fagomraader = Fagomraader(normaliserteFagomraader),
        ),
        satstype,
    )
}

private fun Periode.valider(): Periode {
    val feilregistrert = feilRegPeriode.uppercase()
    require(periodeTomDato == null || periodeTomDato >= periodeFomDato) { "Sluttdato er før startdato" }
    require(feilregistrert == "N" || feilregistrert == "J") { "Ugyldig feilregistreringskode for periode" }
    require(brukerIdPeriode.isNotBlank()) { "Periodebruker mangler" }
    return copy(
        sats = requireNotNull(sats) { "Sats mangler" }.medToDesimaler(),
        feilRegPeriode = feilregistrert,
    )
}

private fun Fagomraade.valider(): Fagomraade {
    val feilregistrert = feilRegFagomraade.uppercase()
    require(kodeFagomraade.isNotBlank()) { "Fagområdekode mangler" }
    require(feilregistrert == "N" || feilregistrert == "J") { "Ugyldig feilregistreringskode for fagområde" }
    return copy(feilRegFagomraade = feilregistrert)
}

private fun BigDecimal.medToDesimaler(): BigDecimal {
    require(stripTrailingZeros().scale() <= 2) { "Beløpet har mer enn to desimaler" }
    return setScale(2)
}
