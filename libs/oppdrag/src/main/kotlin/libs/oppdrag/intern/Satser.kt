package libs.oppdrag.intern

import libs.oppdrag.Sats
import libs.oppdrag.Satstype
import libs.oppdrag.xml.OppdragsLinje150
import libs.oppdrag.xml.TfradragTillegg

internal data class Satser(
    val sats: Sats,
    val vedtakssats: Sats?,
) {
    internal companion object {
        fun fra(linje: OppdragsLinje150): Satser {
            val satstype =
                when (linje.typeSats) {
                    "ENG" -> Satstype.Engangssats
                    "DAG" -> Satstype.Dagsats
                    "UKE" -> Satstype.Ukessats
                    "14D" -> Satstype.Fjortendagerssats
                    "MND" -> Satstype.Månedssats
                    "AAR" -> Satstype.Årsats
                    else -> error("Ukjent satsType: ${linje.typeSats}")
                }

            return Satser(
                sats =
                    when (linje.fradragTillegg) {
                        TfradragTillegg.F -> {
                            Sats(linje.sats.negate(), satstype)
                        }

                        TfradragTillegg.T -> {
                            Sats(linje.sats, satstype)
                        }
                    },
                vedtakssats = linje.vedtakssats157?.vedtakssats?.let { Sats(it, satstype) },
            )
        }
    }
}
