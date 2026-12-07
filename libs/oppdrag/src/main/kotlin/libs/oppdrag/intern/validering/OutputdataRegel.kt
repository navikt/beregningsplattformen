package libs.oppdrag.intern.validering

import libs.oppdrag.xml.Oppdrag110
import libs.oppdrag.xml.OppdragsLinje150

internal class OutputdataRegel(
    oppdrag: Oppdrag110,
) : Valideringsregel {
    private fun OppdragsLinje150.feilmelding(felt: String) = "oppdrags-linje-150 med delytelseId $delytelseId har satt $felt, dette skal kun være i bruk til output!"

    override val feil =
        buildSet {
            if (oppdrag.oppdragGjelder112.isNotEmpty()) add("oppdrag-110 har satt oppdrag-gjelder-112, dette skal kun være i bruk til output!")
            if (oppdrag.oppdragsStatus111.isNotEmpty()) add("oppdrag-110 har satt oppdrag-status-111, dette skal kun være i bruk til output!")

            oppdrag.oppdragsLinje150.forEach { linje ->
                addAll(
                    listOfNotNull(
                        linje.feilmelding("linje-status-151").takeIf { linje.linjeStatus151.isNotEmpty() },
                        linje.feilmelding("klassifikasjon-152").takeIf { linje.klassifikasjon152.isNotEmpty() },
                        linje.feilmelding("skyldner-153").takeIf { linje.skyldner153.isNotEmpty() },
                        linje.feilmelding("kid-154").takeIf { linje.kid154.isNotEmpty() },
                        linje.feilmelding("utbetales-til-155").takeIf { linje.utbetalesTil155.isNotEmpty() },
                    ),
                )
            }
        }
}
