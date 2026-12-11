package libs.oppdrag.intern.validering

import libs.oppdrag.intern.validering.Valideringsutfall.Feil
import libs.oppdrag.xml.Oppdrag110
import libs.oppdrag.xml.OppdragsLinje150

internal class UbrukteFelterPåLinjerRegel(
    oppdrag: Oppdrag110,
) : Valideringsregel {
    private fun OppdragsLinje150.feil(felt: String) = Feil("oppdrags-linje-150 med delytelseId $delytelseId har satt $felt, dette feltet skal ikke være i bruk!")

    override val utfall =
        buildSet {
            oppdrag.oppdragsLinje150.forEach { linje ->
                addAll(
                    listOfNotNull(
                        linje.feil("linje-enhet-160").takeIf { linje.linjeEnhet160.isNotEmpty() },
                        linje.feil("kravhaverId").takeIf { linje.kravhaverId != null },
                        linje.feil("datoKravhaverFom").takeIf { linje.datoKravhaverFom != null },
                        linje.feil("kodeArbeidsgiver til ${linje.kodeArbeidsgiver?.name}").takeIf { linje.kodeArbeidsgiver != null },
                        linje.feil("valuta-190").takeIf { linje.valuta190.isNotEmpty() },
                    ),
                )
            }
        }
}
