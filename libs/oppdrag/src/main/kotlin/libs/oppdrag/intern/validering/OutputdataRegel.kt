package libs.oppdrag.intern.validering

import libs.oppdrag.intern.validering.Valideringsutfall.Feil
import libs.oppdrag.xml.Oppdrag110
import libs.oppdrag.xml.OppdragsLinje150

internal class OutputdataRegel(
    oppdrag: Oppdrag110,
) : Valideringsregel {
    private fun OppdragsLinje150.feil(felt: String) = Feil("oppdrags-linje-150 med delytelseId $delytelseId har satt $felt, dette skal kun være i bruk til output!")

    override val utfall =
        buildSet {
            if (oppdrag.oppdragGjelder112.isNotEmpty()) add(Feil("oppdrag-110 har satt oppdrag-gjelder-112, dette skal kun være i bruk til output!"))
            if (oppdrag.oppdragsStatus111.isNotEmpty()) add(Feil("oppdrag-110 har satt oppdrag-status-111, dette skal kun være i bruk til output!"))

            oppdrag.oppdragsLinje150.forEach { linje ->
                addAll(
                    listOfNotNull(
                        linje.feil("linje-status-151").takeIf { linje.linjeStatus151.isNotEmpty() },
                        linje.feil("klassifikasjon-152").takeIf { linje.klassifikasjon152.isNotEmpty() },
                        linje.feil("skyldner-153").takeIf { linje.skyldner153.isNotEmpty() },
                        linje.feil("kid-154").takeIf { linje.kid154.isNotEmpty() },
                        linje.feil("utbetales-til-155").takeIf { linje.utbetalesTil155.isNotEmpty() },
                    ),
                )
            }
        }
}
