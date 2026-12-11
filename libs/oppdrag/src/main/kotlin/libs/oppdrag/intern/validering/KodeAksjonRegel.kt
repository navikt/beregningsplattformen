package libs.oppdrag.intern.validering

import libs.oppdrag.intern.Aksjonskode
import libs.oppdrag.intern.validering.Valideringsutfall.Feil
import libs.oppdrag.xml.Oppdrag110

internal class KodeAksjonRegel(
    oppdrag: Oppdrag110,
) : Valideringsregel {
    override val utfall =
        setOfNotNull(
            Feil("oppdrag-110 har satt kodeAksjon til ${oppdrag.kodeAksjon}, denne verdien skal ikke være i bruk!")
                .takeIf { Aksjonskode.fraXmlOrNull(oppdrag.kodeAksjon) == null },
        )
}
