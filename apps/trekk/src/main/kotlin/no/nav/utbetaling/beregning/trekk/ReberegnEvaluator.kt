package no.nav.utbetaling.beregning.trekk

import no.nav.utbetaling.beregning.trekk.domain.Trekkvedtak
import no.nav.utbetaling.beregning.trekk.dto.Trekk

object ReberegnEvaluator {
    // dersom det er endring på saldobeløp, periodedatoer, periodestatus, trekkvedtakstatus eller fagområder vil det påvirke trekkberegningen.
    // De trekkvedtakene som OS sender vil inneholde kun de fagområder og trekkperioder som har løpenr = 9999. Normalt vil de også ha en feilregertreringskode = N (dvs ikke feilregistrert).
    // Ved patch-jobber eller opphør av trekkperioder på OS kan det forekomme at trekkperioder med løpenr = 9999 vil få feilregistreringskode = J.
    // OS vil kun sende siste gyldige tilstand for trekkvedtaket og ikke tidligere historikk for perioder. Historiske trekkvedtaksdata vil lagres i trekkvedtak-historikk.

    fun erReberegningKvalifisert(
        eksisterendeTrekkVedtak: Trekkvedtak,
        endredeTrekkvedtak: Trekk,
    ): Boolean = erReberegningKvalifisert(eksisterendeTrekkVedtak, endredeTrekkvedtak.valider())

    internal fun erReberegningKvalifisert(
        eksisterende: Trekkvedtak,
        endret: ValidertTrekk,
    ): Boolean =
        erSaldoEllerGyldigTomEndret(eksisterende, endret.trekk) ||
            erTrekkstatusEndret(eksisterende, endret.trekk) ||
            erTrekkperiodeEndret(eksisterende, endret) ||
            erFagomraaderEndret(eksisterende, endret.trekk)

    private fun erSaldoEllerGyldigTomEndret(
        eksisterende: Trekkvedtak,
        endret: Trekk,
    ): Boolean =
        eksisterende.belopSaldo?.stripTrailingZeros() != endret.belopSaldo?.stripTrailingZeros() ||
            eksisterende.gyldigTom != endret.datoGyldigTom

    private fun erTrekkstatusEndret(
        eksisterende: Trekkvedtak,
        endret: Trekk,
    ): Boolean = eksisterende.trekkstatus.name != endret.trekkstatus

    private fun erTrekkperiodeEndret(
        eksisterende: Trekkvedtak,
        endret: ValidertTrekk,
    ): Boolean {
        val eksisterendePerioder = eksisterende.trekkperioder.associateBy { it.datoFom to it.datoTom }
        val mottattePerioder =
            endret.trekk.perioder.periode
                .associateBy { it.periodeFomDato to it.periodeTomDato }
        if (eksisterendePerioder.keys != mottattePerioder.keys) return true

        return mottattePerioder.any { (noekkel, periode) ->
            val lagret = eksisterendePerioder.getValue(noekkel)
            lagret.sats.compareTo(requireNotNull(periode.sats)) != 0 ||
                lagret.satstype != endret.satstype ||
                lagret.feilReg != (periode.feilRegPeriode == "J")
        }
    }

    private fun erFagomraaderEndret(
        eksisterende: Trekkvedtak,
        endret: Trekk,
    ): Boolean {
        val eksisterendeFagomraader = eksisterende.fagomraader.associateBy { it.fagomraadeKode }
        val mottatteFagomraader = endret.fagomraader.fagomraade.associateBy { it.kodeFagomraade }
        if (eksisterendeFagomraader.keys != mottatteFagomraader.keys) return true

        return mottatteFagomraader.any { (kode, fagomraade) ->
            eksisterendeFagomraader.getValue(kode).aktiv == (fagomraade.feilRegFagomraade == "J")
        }
    }
}
