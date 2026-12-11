package libs.oppdrag.intern.validering

import libs.oppdrag.intern.validering.Valideringsutfall.Feil
import libs.oppdrag.xml.Oppdrag110

internal class DatoKlassifikFomRegel(
    oppdrag: Oppdrag110,
) : Valideringsregel {
    override val utfall =
        oppdrag.oppdragsLinje150
            .filter { it.datoKlassifikFom != null }
            .filter { it.datoKlassifikFom != it.datoVedtakFom }
            .map { linje ->
                Feil("oppdrags-linje-150 med delytelseId ${linje.delytelseId} har satt datoKlassifikFom til noe annet enn datoVedtakFom, dette skal ikke skje!")
            }.toSet()
}
