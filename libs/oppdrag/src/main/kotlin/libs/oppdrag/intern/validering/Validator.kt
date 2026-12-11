package libs.oppdrag.intern.validering

import libs.oppdrag.xml.Oppdrag110

internal object Validator {
    fun valider(oppdrag: Oppdrag110) = aktiveRegler.flatMap { regel -> regel(oppdrag).utfall }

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

internal sealed interface Valideringsutfall {
    val melding: String

    data class Feil(
        override val melding: String,
    ) : Valideringsutfall

    data class Advarsel(
        override val melding: String,
    ) : Valideringsutfall
}

internal sealed interface Valideringsregel {
    val utfall: Set<Valideringsutfall>
}
