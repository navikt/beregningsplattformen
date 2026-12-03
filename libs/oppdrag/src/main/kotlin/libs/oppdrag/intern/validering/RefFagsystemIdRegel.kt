package libs.oppdrag.intern.validering

import libs.oppdrag.xml.Oppdrag110

internal class RefFagsystemIdRegel(
    oppdrag: Oppdrag110,
) : Valideringsregel {
    private val linjerMedRefFagsystemId = oppdrag.oppdragsLinje150.filter { it.refFagsystemId != null }

    override val feil =
        when {
            linjerMedRefFagsystemId.isEmpty() -> emptySet()
            oppdrag.fagsystemId == null -> setOf("oppdrag-110 har ikke satt fagsystemId!")
            else ->
                linjerMedRefFagsystemId
                    .filter { it.refFagsystemId != oppdrag.fagsystemId }
                    .map { linje ->
                        "oppdrags-linje-150 med delytelseId ${linje.delytelseId} har satt refFagsystemId til en annen verdi enn fagsystemId i oppdrag-110!"
                    }.toSet()
        }
}
