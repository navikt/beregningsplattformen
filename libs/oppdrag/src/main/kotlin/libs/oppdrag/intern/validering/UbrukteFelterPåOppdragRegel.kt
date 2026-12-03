package libs.oppdrag.intern.validering

import libs.oppdrag.xml.Oppdrag110

internal class UbrukteFelterPåOppdragRegel(
    oppdrag: Oppdrag110,
) : Valideringsregel {
    override val feil =
        buildSet {
            if (oppdrag.belopsGrense130.isNotEmpty()) add("oppdrag-110 har satt belops-grense-130, dette feltet skal ikke være i bruk!")
            if (oppdrag.bilagstype113 != null) add("oppdrag-110 har satt bilagstype-113, dette feltet skal ikke være i bruk av fagrutiner!")
        }
}
