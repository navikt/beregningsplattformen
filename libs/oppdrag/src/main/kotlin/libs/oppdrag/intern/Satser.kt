package libs.oppdrag.intern

import libs.oppdrag.Sats
import libs.oppdrag.xml.OppdragsLinje150
import libs.oppdrag.xml.TfradragTillegg

internal data class Satser(
    val sats: Sats,
    val vedtakssats: Sats?,
) {
    internal companion object {
        fun fra(linje: OppdragsLinje150) =
            Satser(
                sats =
                    when (linje.fradragTillegg) {
                        TfradragTillegg.F -> {
                            Sats(linje.sats.negate(), linje.typeSats)
                        }

                        TfradragTillegg.T -> {
                            Sats(linje.sats, linje.typeSats)
                        }
                    },
                vedtakssats = linje.vedtakssats157?.vedtakssats?.let { Sats(it, linje.typeSats) },
            )
    }
}
