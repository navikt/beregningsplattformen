package libs.domene.skattekort

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
enum class ResultatForSkattekort(
    val value: String,
) {
    @SerialName("ikkeSkattekort")
    IKKE_SKATTEKORT("ikkeSkattekort"),

    @SerialName("ikkeTrekkplikt")
    IKKE_TREKKPLIKT("ikkeTrekkplikt"),

    @SerialName("skattekortopplysningerOK")
    SKATTEKORTOPPLYSNINGER_OK("skattekortopplysningerOK"),

    @SerialName("ugyldigOrganisasjonsnummer")
    UGYLDIG_ORGANISASJONSNUMMER("ugyldigOrganisasjonsnummer"),

    @SerialName("ugyldigFoedselsEllerDnummer")
    UGYLDIG_FOEDSELS_ELLER_DNUMMER("ugyldigFoedselsEllerDnummer"),

    @SerialName("utgaattDnummerSkattekortForFoedselsnummerErLevert")
    UTGAATT_DNUMMER_SKATTEKORT_FOR_FOEDSELSNUMMER_ER_LEVERT("utgaattDnummerSkattekortForFoedselsnummerErLevert"),

    @SerialName("registrertSomDoed")
    REGISTRERT_SOM_DOED("registrertSomDoed"),

    @SerialName("trekkEtterReglerOmKildeskattPaaPensjon15Prosent")
    TREKK_ETTER_REGLER_OM_KILDESKATT_PAA_PENSJON_15_PROSENT("trekkEtterReglerOmKildeskattPaaPensjon15Prosent"),
    ;

    companion object {
        fun fromValue(value: String): ResultatForSkattekort = requireNotNull(entries.find { it.value == value }) { "Ukjent resultatkode for skattekort" }
    }
}
