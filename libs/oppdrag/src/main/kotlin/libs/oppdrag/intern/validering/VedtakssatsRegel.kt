package libs.oppdrag.intern.validering

import java.math.BigDecimal.ZERO
import java.time.LocalDate

import libs.oppdrag.Fagområde
import libs.oppdrag.intern.validering.Valideringsutfall.Feil
import libs.oppdrag.xml.Oppdrag110
import libs.oppdrag.xml.OppdragsLinje150
import libs.oppdrag.xml.TfradragTillegg

internal class VedtakssatsRegel(
    oppdrag: Oppdrag110,
) : Valideringsregel {
    private val fagområde = Fagområde(oppdrag.kodeFagomraade)
    private val linjer = oppdrag.oppdragsLinje150

    override val utfall =
        if (fagområde in måSetteVedtakssats) {
            linjer
                .flatMap { linje ->
                    buildSet {
                        if (linje.vedtakssats157 == null) {
                            add(Feil("oppdrags-linje-150 med delytelseId ${linje.delytelseId} mangler vedtakssats157. Det må settes for fagområde ${fagområde.fagområde}"))
                        } else {
                            if (linje.vedtakssats157.vedtakssats < ZERO) add(Feil("oppdrags-linje-150 med delytelseId ${linje.delytelseId} har negativ vedtakssats"))
                            if (linje.vedtakssats157.vedtakssats < linje.sats) add(forLavVedtakssats(fagområde, linje))
                            if (linje.fradragTillegg == TfradragTillegg.F) add(Feil("oppdrags-linje-150 med delytelseId ${linje.delytelseId} har vedtakssats og fradrag. Dette kan ikke kombineres"))
                        }
                    }
                }.toSet()
        } else {
            linjer
                .filter { it.vedtakssats157 != null }
                .map { Feil("oppdrags-linje-150 med delytelseId ${it.delytelseId} har vedtakssats157. Det kan ikke settes for fagområde ${fagområde.fagområde}") }
                .toSet()
        }

    private companion object {
        private val ArbeidsavklaringspengerKelvin = Fagområde("AAP")
        private val ArbeidsavklaringspengerArena = Fagområde("AAPARENA")
        private val DagpengerDpSak = Fagområde("DP")
        private val DagpengerArena = Fagområde("DPARENA")

        private val måSetteVedtakssats = setOf(ArbeidsavklaringspengerKelvin, ArbeidsavklaringspengerArena, DagpengerDpSak, DagpengerArena)

        private fun forLavVedtakssats(
            fagområde: Fagområde,
            linje: OppdragsLinje150,
        ): Valideringsutfall {
            val melding = "oppdrags-linje-150 med delytelseId ${linje.delytelseId} har vedtakssats lavere enn sats"
            return when {
                fagområde != ArbeidsavklaringspengerKelvin -> Feil(melding)
                linje.datoVedtakFom >= LocalDate.of(2026, 10, 12) -> Feil(melding)
                // AAP-linjer med dager før 12. oktober 2026 kan ha vedtakssats lavere enn sats fordi
                // barnetillegget var bakt inn i satsen, men det var glemt å bake det inn i vedtakssatsen.
                else -> Valideringsutfall.Advarsel(melding)
            }
        }
    }
}
