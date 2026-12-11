package libs.oppdrag.intern.validering

import libs.oppdrag.intern.validering.Valideringsutfall.Feil
import libs.oppdrag.xml.Oppdrag110

internal class UbrukteFelterPåOppdragRegel(
    oppdrag: Oppdrag110,
) : Valideringsregel {
    override val utfall =
        buildSet {
            if (oppdrag.belopsGrense130.isNotEmpty()) add(Feil("oppdrag-110 har satt belops-grense-130, dette feltet skal ikke være i bruk!"))
            if (oppdrag.bilagstype113 != null) add(Feil("oppdrag-110 har satt bilagstype-113, dette feltet skal ikke være i bruk av fagrutiner!"))
        }
}
