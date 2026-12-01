package no.nav.utbetaling.beregning.skattekort.intern

import java.math.BigDecimal
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneOffset

internal data class Skattekort(
    val id: Long? = null,
    val personident: String,
    val inntektsaar: Int,
    val kilde: String,
    val identifikator: Int?,
    val utstedtDato: LocalDate?,
    val tilleggsopplysning: Set<Tilleggsopplysning> = emptySet(),
    val forskuddsTrekk: List<Forskuddstrekk> = emptyList(),
    val tidspktReg: OffsetDateTime = OffsetDateTime.now(ZoneOffset.UTC),
)

internal data class Forskuddstrekk(
    val typeForskuddsTrekk: ForskuddstrekkType,
    val trekkKode: ForskuddstrekkKode,
    val trekktabell: String? = null,
    val prosentsats: BigDecimal? = null,
    val antallMndForTrekk: BigDecimal? = null,
    val frikortBelop: Int? = null,
    val tidspktReg: OffsetDateTime = OffsetDateTime.now(ZoneOffset.UTC),
)

internal enum class ForskuddstrekkKode(
    val value: String,
) {
    LOENN_FRA_HOVEDARBEIDSGIVER("loennFraHovedarbeidsgiver"),
    LOENN_FRA_BIARBEIDSGIVER("loennFraBiarbeidsgiver"),
    LOENN_FRA_NAV("loennFraNAV"),
    PENSJON("pensjon"),
    PENSJON_FRA_NAV("pensjonFraNAV"),
    LOENN_TIL_UTENRIKSTJENESTEMANN("loennTilUtenrikstjenestemann"),
    LOENN_KUN_TRYGDEAVGIFT_TIL_UTENLANDSK_BORGER("loennKunTrygdeavgiftTilUtenlandskBorger"),
    LOENN_KUN_TRYGDEAVGIFT_TIL_UTENLANDSK_BORGER_SOM_GRENSEGJENGER("loennKunTrygdeavgiftTilUtenlandskBorgerSomGrensegjenger"),
    UFOERETRYGD_FRA_NAV("ufoeretrygdFraNAV"),
    UFOEREYTELSER_FRA_ANDRE("ufoereytelserFraAndre"),
    INTRODUKSJONSSTOENAD("introduksjonsstoenad"),
    ;

    companion object {
        fun fromValue(kode: String): ForskuddstrekkKode = entries.find { it.value == kode } ?: throw IllegalArgumentException("Ukjent trekkode")
    }
}

internal enum class Tilleggsopplysning(
    val value: String,
) {
    OPPHOLD_PAA_SVALBARD("oppholdPaaSvalbard"),
    KILDESKATT_PENSJONIST("kildeskattpensjonist"),
    OPPHOLD_I_TILTAKSSONE("oppholdITiltakssone"),
    KILDESKATT_PAA_LOENN("kildeskattPaaLoenn"),
    ;

    companion object {
        fun fromValue(value: String): Tilleggsopplysning = entries.find { it.value == value } ?: throw IllegalArgumentException("Ukjent tilleggsopplysning")
    }
}

internal enum class ForskuddstrekkType(
    val value: String,
) {
    FRIKORT("frikort"),
    TABELLKORT("tabell"),
    PROSENTKORT("prosent"),
    ;

    companion object {
        fun fromValue(value: String): ForskuddstrekkType = entries.find { it.value == value } ?: throw IllegalArgumentException("Ukjent forskuddstrekktype")
    }
}
