package libs.oppdrag.intern.validering

import java.math.BigDecimal
import java.math.BigDecimal.ZERO
import java.time.LocalDate

import libs.oppdrag.Fagområde
import libs.oppdrag.xml.Oppdrag110
import libs.oppdrag.xml.OppdragsLinje150
import libs.oppdrag.xml.TfradragTillegg

internal class VedtakssatsRegel(
    oppdrag: Oppdrag110,
) : Valideringsregel {
    private val fagområde = Fagområde(oppdrag.kodeFagomraade)
    private val linjer = oppdrag.oppdragsLinje150

    override val feil =
        if (fagområde in måSetteVedtakssats) {
            linjer
                .flatMap { linje ->
                    buildSet {
                        if (linje.vedtakssats157 == null) {
                            add("oppdrags-linje-150 med delytelseId ${linje.delytelseId} mangler vedtakssats157. Det må settes for fagområde ${fagområde.fagområde}")
                        } else {
                            if (linje.vedtakssats157.vedtakssats < ZERO) add("oppdrags-linje-150 med delytelseId ${linje.delytelseId} har negativ vedtakssats")
                            if (harUgyldigLavVedtakssats(fagområde, linje, linje.vedtakssats157.vedtakssats)) {
                                add("oppdrags-linje-150 med delytelseId ${linje.delytelseId} har vedtakssats lave enn sats")
                            }
                            if (linje.fradragTillegg == TfradragTillegg.F) add("oppdrags-linje-150 med delytelseId ${linje.delytelseId} har vedtakssats og fradrag. Dette kan ikke kombineres")
                        }
                    }
                }.toSet()
        } else {
            linjer
                .filter { it.vedtakssats157 != null }
                .map { "oppdrags-linje-150 med delytelseId ${it.delytelseId} har vedtakssats157. Det kan ikke settes for fagområde ${fagområde.fagområde}" }
                .toSet()
        }

    private companion object {
        private val ArbeidsavklaringspengerKelvin = Fagområde("AAP")
        private val ArbeidsavklaringspengerArena = Fagområde("AAPARENA")
        private val DagpengerDpSak = Fagområde("DP")
        private val DagpengerArena = Fagområde("DPARENA")

        private val måSetteVedtakssats = setOf(ArbeidsavklaringspengerKelvin, ArbeidsavklaringspengerArena, DagpengerDpSak, DagpengerArena)

        private fun harUgyldigLavVedtakssats(
            fagområde: Fagområde,
            linje: OppdragsLinje150,
            vedtakssats: BigDecimal,
        ): Boolean {
            if (vedtakssats >= linje.sats) return false
            if (fagområde != ArbeidsavklaringspengerKelvin) return true
            if (linje.datoVedtakFom >= LocalDate.of(2026, 10, 12)) return true
            /** AAP-linjer med dager før 12. oktober 2026 kan ha vedtakssats lavere enn sats fordi
             *  barnetillegget var bakt inn i satsen, men det var glemt å bake det inn i vedtakssatsen.
             */
            // TODO: Dette ble litt grisete, kanskje introdusere Error/Warning fra en regel?
            return false
        }
    }
}
