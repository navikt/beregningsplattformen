package libs.oppdrag.intern.validering

import libs.oppdrag.intern.validering.Valideringsutfall.Feil
import libs.oppdrag.xml.Oppdrag110
import libs.oppdrag.xml.OppdragsLinje150

internal class StormaskingenererteFelterRegel(
    oppdrag: Oppdrag110,
) : Valideringsregel {
    private fun OppdragsLinje150.feil(felt: String) = Feil("oppdrags-linje-150 med delytelseId $delytelseId har satt $felt, dette skal kun være en verdi som blir generert på stormaskin!")

    override val utfall =
        buildSet {
            if (oppdrag.oppdragsId != null) {
                add(Feil("oppdrag-110 har oppdragId, dette skal kun være en verdi som blir generert på stormaskin!"))
            }

            oppdrag.oppdragsLinje150.forEach { linje ->
                addAll(
                    listOfNotNull(
                        linje.feil("linjeId").takeIf { linje.linjeId != null },
                        linje.feil("refLinjeId").takeIf { linje.refLinjeId != null },
                        linje.feil("refOppdragsId").takeIf { linje.refOppdragsId != null },
                    ),
                )
            }
        }
}
