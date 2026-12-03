package libs.oppdrag.intern.validering

import libs.oppdrag.xml.Oppdrag110
import libs.oppdrag.xml.OppdragsLinje150

internal class UbrukteFelterPåLinjerRegel(
    oppdrag: Oppdrag110,
) : Valideringsregel {
    private fun OppdragsLinje150.feilmelding(felt: String) = "oppdrags-linje-150 med delytelseId $delytelseId har satt $felt, dette feltet skal ikke være i bruk!"

    override val feil =
        buildSet {
            if (oppdrag.belopsGrense130.isNotEmpty()) add("oppdrag-110 har satt belops-grense-130, dette feltet skal ikke være i bruk!")

            oppdrag.oppdragsLinje150.forEach { linje ->
                addAll(
                    listOfNotNull(
                        linje.feilmelding("linje-enhet-160").takeIf { linje.linjeEnhet160.isNotEmpty() },
                        linje.feilmelding("kravhaverId").takeIf { linje.kravhaverId != null },
                        linje.feilmelding("datoKravhaverFom").takeIf { linje.datoKravhaverFom != null },
                        linje.feilmelding("kodeArbeidsgiver til ${linje.kodeArbeidsgiver?.name}").takeIf { linje.kodeArbeidsgiver != null },
                        linje.feilmelding("valuta-190").takeIf { linje.valuta190.isNotEmpty() },
                    ),
                )
            }
        }
}
