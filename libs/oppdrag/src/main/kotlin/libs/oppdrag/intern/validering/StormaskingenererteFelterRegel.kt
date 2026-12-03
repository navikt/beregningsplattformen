package libs.oppdrag.intern.validering

import libs.oppdrag.xml.Oppdrag110
import libs.oppdrag.xml.OppdragsLinje150

internal class StormaskingenererteFelterRegel(
    oppdrag: Oppdrag110,
) : Valideringsregel {
    private fun OppdragsLinje150.feilmelding(felt: String) = "oppdrags-linje-150 med delytelseId $delytelseId har satt $felt, dette skal kun være en verdi som blir generert på stormaskin!"

    override val feil =
        buildSet {
            if (oppdrag.oppdragsId != null) {
                add("oppdrag-110 har oppdragId, dette skal kun være en verdi som blir generert på stormaskin!")
            }

            oppdrag.oppdragsLinje150.forEach { linje ->
                addAll(
                    listOfNotNull(
                        linje.feilmelding("linjeId").takeIf { linje.linjeId != null },
                        linje.feilmelding("refLinjeId").takeIf { linje.refLinjeId != null },
                        linje.feilmelding("refOppdragsId").takeIf { linje.refOppdragsId != null },
                    ),
                )
            }
        }
}
