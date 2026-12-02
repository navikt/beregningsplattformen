package libs.oppdrag.intern

import java.math.BigDecimal.ZERO

import libs.oppdrag.Fagområde
import libs.oppdrag.Sats
import libs.oppdrag.UgyldigInnsendingException.Companion.valider
import libs.oppdrag.xml.OppdragsLinje150
import libs.oppdrag.xml.TfradragTillegg

internal data class Satser(
    val sats: Sats,
    val vedtakssats: Sats?,
) {
    internal companion object {
        fun fra(
            fagområde: Fagområde,
            linje: OppdragsLinje150,
        ): Satser {
            val vedtakssats = validertVedtakssats(fagområde, linje)
            return Satser(
                sats = validertSats(linje, vedtakssats),
                vedtakssats = vedtakssats,
            )
        }

        private fun validertSats(
            linje: OppdragsLinje150,
            vedtakssats: Sats?,
        ): Sats {
            valider(linje.sats >= ZERO) { "Kan ikke oppgi negativ sats. Om det skal være et fradrag må fradragTillegg settes til 'F'" }
            return when (linje.fradragTillegg) {
                TfradragTillegg.F -> {
                    valider(vedtakssats == null) { "Det er ikke tillatt å sette vedtakssats i kombinasjon med fradrag!" }
                    Sats(linje.sats.negate(), linje.typeSats)
                }

                TfradragTillegg.T -> {
                    Sats(linje.sats, linje.typeSats)
                }
            }
        }

        private fun validertVedtakssats(
            fagområde: Fagområde,
            linje: OppdragsLinje150,
        ): Sats? {
            val vedtakssats = linje.vedtakssats157?.vedtakssats
            if (vedtakssats == null) {
                valider(fagområde !in måSetteVedtakssats) { "Vedtakssats må settes for fagområde ${fagområde.fagområde}!" }
                return null
            }
            valider(vedtakssats >= ZERO) { "Kan ikke oppgi negativ vedtakssats." }
            valider(fagområde in måSetteVedtakssats) { "Vedtakssats kan ikke settes for fagområde ${fagområde.fagområde}!" }
            return Sats(vedtakssats, linje.typeSats)
        }

        private val måSetteVedtakssats = setOf(Fagområde("DP"), Fagområde("AAP"))
    }
}
