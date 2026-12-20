package apps.beregningsplattform.skattekortmottak.intern

import java.math.BigDecimal

import libs.domene.skattekort.Forskuddstrekk
import libs.domene.skattekort.ForskuddstrekkKode
import libs.domene.skattekort.ForskuddstrekkType
import libs.domene.skattekort.ResultatForSkattekort
import libs.domene.skattekort.Skattekort
import libs.domene.skattekort.Tilleggsopplysning

internal fun SkattekortBestillingResponse.toSkattekort(): Skattekort =
    Skattekort(
        personident = fnr,
        inntektsaar = inntektsaar,
        kilde = kilde,
        identifikator = identifikator,
        utstedtDato = utstedtDato,
        resultatForSkattekort = resultatForSkattekort?.let(ResultatForSkattekort::fromValue),
        tilleggsopplysning =
            tilleggsopplysningList
                .map { verdi ->
                    requireNotNull(Tilleggsopplysning.entries.find { it.value == verdi }) { "Ukjent tilleggsopplysning" }
                }.toSet(),
        forskuddsTrekk =
            forskuddstrekkList.map { trekk ->
                val type = getForskuddstrekkType(trekk)
                val tabell = trekk.trekktabell
                val prosent = trekk.prosentkort
                val frikort = trekk.frikort
                val prosentsats = tabell?.prosentSats ?: prosent?.prosentSats
                val maaneder = tabell?.antallMaanederForTrekk ?: prosent?.antallMaanederForTrekk
                require(tabell == null || tabell.tabellnummer.isNotBlank()) { "Tabellnummer mangler" }
                require(prosentsats == null || (prosentsats in BigDecimal.ZERO..BigDecimal("100") && prosentsats.stripTrailingZeros().scale() <= 2)) {
                    "Ugyldig prosentsats"
                }
                require(maaneder == null || (maaneder > BigDecimal.ZERO && maaneder <= BigDecimal("12") && maaneder.stripTrailingZeros().scale() <= 1)) {
                    "Ugyldig antall trekkmåneder"
                }
                require(frikort?.frikortBeloep == null || frikort.frikortBeloep >= 0) { "Ugyldig frikortbeløp" }
                Forskuddstrekk(
                    trekkKode = requireNotNull(ForskuddstrekkKode.entries.find { it.value == trekk.trekkode }) { "Ukjent trekkode" },
                    typeForskuddsTrekk = type,
                    trekktabell = tabell?.tabellnummer,
                    prosentsats = prosentsats,
                    antallMndForTrekk = maaneder,
                    frikortBelop = frikort?.frikortBeloep,
                )
            },
    )

private fun getForskuddstrekkType(response: ForskuddstrekkResponse): ForskuddstrekkType {
    require(listOf(response.frikort, response.trekktabell, response.prosentkort).count { it != null } == 1) {
        "Forskuddstrekk må ha nøyaktig én trekktype"
    }
    return when {
        response.frikort != null -> ForskuddstrekkType.FRIKORT
        response.trekktabell != null -> ForskuddstrekkType.TABELLKORT
        response.prosentkort != null -> ForskuddstrekkType.PROSENTKORT
        else -> throw IllegalArgumentException("Trekktypen mangler")
    }
}
