package libs.oppdrag.intern.validering

import libs.oppdrag.intern.Statuser
import libs.oppdrag.xml.Oppdrag110

internal class KodeStatusRegel(
    oppdrag: Oppdrag110,
) : Valideringsregel {
    override val feil =
        oppdrag.kodeStatus
            ?.takeIf { Statuser.oppdragstatuser[it.name] == null }
            ?.let { setOf("oppdrag-110 har satt kodeStatus=${it.name}, dette skal kun være en verdi som blir generert på stormaskin!") }
            ?: emptySet()
}
