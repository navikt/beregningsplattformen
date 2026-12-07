package libs.oppdrag.intern.validering

import libs.oppdrag.UgyldigInnsendingException.Companion.valider
import libs.oppdrag.xml.Oppdrag110

internal class Validator(
    oppdrag: Oppdrag110,
) {
    init {
        val valideringsfeil = aktiveRegler.flatMap { regel -> regel(oppdrag).feil }
        valider(valideringsfeil.isEmpty()) {
            valideringsfeil.joinToString("\n")
        }
    }

    private companion object {
        private val aktiveRegler: List<(Oppdrag110) -> Valideringsregel> =
            listOf(
                ::OutputdataRegel,
                ::StormaskingenererteFelterRegel,
                ::KodeStatusRegel,
                ::UbrukteFelterPåOppdragRegel,
                ::UbrukteFelterPåLinjerRegel,
                ::RefFagsystemIdRegel,
                ::DatoKlassifikFomRegel,
                ::KodeAksjonRegel,
                ::SatsRegel,
                ::VedtakssatsRegel,
            )
    }
}

internal sealed interface Valideringsregel {
    val feil: Set<String>
}
