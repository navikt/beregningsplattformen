package no.nav.utbetaling.beregning.trekk

import java.math.BigDecimal

import no.nav.utbetaling.beregning.trekk.domain.SatsType
import no.nav.utbetaling.beregning.trekk.domain.Trekkstatus
import no.nav.utbetaling.beregning.trekk.dto.Fagomraader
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
    val satstype = SatsType.entries.singleOrNull { it.name == kodeTrekkAlternativ.takeLast(1).uppercase() }
    requireNotNull(satstype) { "Ugyldig satstype i trekkalternativet" }
    val status =
        trekkstatus?.uppercase()?.let { verdi ->
            Trekkstatus.entries.singleOrNull { it.name == verdi } ?: throw IllegalArgumentException("Ugyldig trekkstatus")
        } ?: Trekkstatus.LOPE
    val perioder = perioder.periode.filter { it.lopenrPeriode == 9999 }
    val fagomraader = fagomraader.fagomraade.filter { it.lopenrFagomraade == 9999 }
    val normalisertePerioder =
        perioder.map { periode ->
            require(periode.periodeTomDato == null || periode.periodeTomDato >= periode.periodeFomDato) { "Sluttdato er før startdato" }
            require(periode.feilRegPeriode.uppercase() in setOf("N", "J")) { "Ugyldig feilregistreringskode for periode" }
            require(periode.brukerIdPeriode.isNotBlank()) { "Periodebruker mangler" }
            periode.copy(
                sats = requireNotNull(periode.sats) { "Sats mangler" }.medToDesimaler(),
                feilRegPeriode = periode.feilRegPeriode.uppercase(),
            )
        }
    val normaliserteFagomraader =
        fagomraader.map { fagomraade ->
            require(fagomraade.kodeFagomraade.isNotBlank()) { "Fagområdekode mangler" }
            require(fagomraade.feilRegFagomraade.uppercase() in setOf("N", "J")) { "Ugyldig feilregistreringskode for fagområde" }
            fagomraade.copy(feilRegFagomraade = fagomraade.feilRegFagomraade.uppercase())
        }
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

private fun BigDecimal.medToDesimaler(): BigDecimal {
    require(stripTrailingZeros().scale() <= 2) { "Beløpet har mer enn to desimaler" }
    return setScale(2)
}
