package no.nav.utbetaling.beregning.skattekort.intern

import java.time.ZoneOffset

import domene.skattekort.Forskuddstrekk
import domene.skattekort.ForskuddstrekkId
import domene.skattekort.ForskuddstrekkKode
import domene.skattekort.ForskuddstrekkType
import domene.skattekort.Skattekort
import domene.skattekort.SkattekortId
import domene.skattekort.Tilleggsopplysning
import kotliquery.Row

internal class SkattekortRepository {
    private fun Row.toSkattekort(): Skattekort =
        Skattekort(
            id = SkattekortId(long("id")),
            personident = string("personident"),
            inntektsaar = int("inntektsaar"),
            kilde = string("kilde"),
            identifikator = intOrNull("identifikator"),
            utstedtDato = localDateOrNull("utstedt_dato"),
            tilleggsopplysning =
                stringOrNull("tilleggsopplysning")
                    ?.split(",")
                    ?.map { verdi ->
                        Tilleggsopplysning.entries.find { it.name == verdi }
                            ?: throw IllegalArgumentException("Ukjent tilleggsopplysning")
                    }?.toSet()
                    ?: emptySet(),
            tidspktReg = offsetDateTime("tidspkt_reg").withOffsetSameInstant(ZoneOffset.UTC).toLocalDateTime(),
        )

    private fun Row.toForskuddstrekk(): Forskuddstrekk =
        Forskuddstrekk(
            id = ForskuddstrekkId(long("id")),
            typeForskuddsTrekk = ForskuddstrekkType.fromValue(string("type_forskuddstrekk")),
            trekkKode = ForskuddstrekkKode.fromValue(string("trekkode")),
            trekktabell = stringOrNull("trekktabell"),
            prosentsats = bigDecimalOrNull("prosentsats"),
            antallMndForTrekk = bigDecimalOrNull("antall_mnd_for_trekk"),
            frikortBelop = intOrNull("frikort_belop"),
            tidspktReg = offsetDateTime("tidspkt_reg").withOffsetSameInstant(ZoneOffset.UTC).toLocalDateTime(),
        )
}
