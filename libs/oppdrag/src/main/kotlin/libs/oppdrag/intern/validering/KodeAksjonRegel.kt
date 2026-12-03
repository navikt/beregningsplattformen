package libs.oppdrag.intern.validering

import libs.oppdrag.intern.Aksjonskode
import libs.oppdrag.xml.Oppdrag110

internal class KodeAksjonRegel(
    oppdrag: Oppdrag110,
) : Valideringsregel {
    override val feil =
        setOfNotNull(
            "oppdrag-110 har satt kodeAksjon til ${oppdrag.kodeAksjon}, denne verdien skal ikke være i bruk!"
                .takeIf { Aksjonskode.fraXmlOrNull(oppdrag.kodeAksjon) == null },
        )
}
