package libs.oppdrag.intern.validering

import java.math.BigDecimal.ZERO

import libs.oppdrag.xml.Oppdrag110

internal class SatsRegel(
    oppdrag: Oppdrag110,
) : Valideringsregel {
    override val feil =
        oppdrag.oppdragsLinje150
            .filter { it.sats < ZERO }
            .map { "oppdrags-linje-150 med delytelseId ${it.delytelseId} har negativ sats. Om det skal være et fradrag må fradragTillegg settes til 'F'" }
            .toSet()
}
