package libs.oppdrag.intern

import java.time.LocalDate

import libs.oppdrag.DelytelseId
import libs.oppdrag.Oppdrag
import libs.oppdrag.Oppdragstidslinje
import libs.oppdrag.intern.Linjer.Companion.delytelseId
import libs.oppdrag.xml.Oppdrag110
import libs.tid.Periode

internal object DatoMetrikker {
    fun fra(
        oppdrag: Collection<Oppdrag110>,
        oppdragstidslinje: Oppdragstidslinje,
    ) = runCatching {
        listOf(
            Oppdrag.Metrikk(
                "innsendte_datoer",
                forekomster =
                    registrerForekomster(oppdrag, Periodetype.Oppdrag) { etOppdrag ->
                        kjedeperioder(oppdragstidslinje, etOppdrag)
                    },
            ),
        )
    }.getOrDefault(emptyList())

    fun fra(oppdrag: Collection<Oppdrag110>) =
        runCatching {
            listOf(
                Oppdrag.Metrikk(
                    "innsendte_datoer",
                    forekomster =
                        registrerForekomster(oppdrag, Periodetype.Innsending) { oppdrag110 ->
                            kjedeperioder(oppdrag110)
                        },
                ),
                Oppdrag.Metrikk(
                    "innsendte_datoer",
                    forekomster =
                        registrerForekomster(oppdrag, Periodetype.Linje) { oppdrag110 ->
                            linjeperioder(oppdrag110)
                        },
                ),
            )
        }.getOrDefault(emptyList())

    // Kjedeperioder fra en innsending
    private fun kjedeperioder(oppdrag: Oppdrag110) =
        Linjer.fra(oppdrag).mapNotNull { (_, linjer) ->
            val linjerForKjede = linjer.aktive.toMap().mapValues { (_, linje) -> linje.delytelseId() }
            val periode = linjerForKjede.keys.omsluttendePeriode() ?: return@mapNotNull null
            periode to linjerForKjede.values
        }

    // Linjene slik de er i innsendingen, uten å hensynta kjeding
    private fun linjeperioder(oppdrag: Oppdrag110) =
        oppdrag.oppdragsLinje150.map { linje ->
            val periode =
                when (linje.datoVedtakTom) {
                    null -> Periode.ÅpenPeriode(linje.datoVedtakFom)
                    else -> Periode.LukketPeriode(linje.datoVedtakFom, linje.datoVedtakTom)
                }
            periode to listOf(linje.delytelseId())
        }

    // Kjedeperioder fra et oppdrag (potensielt sammensatt av fler innsendinger)
    private fun kjedeperioder(
        oppdragstidslinje: Oppdragstidslinje,
        oppdrag: Oppdrag110,
    ): List<Pair<Periode, Collection<DelytelseId>>> {
        val relevante =
            oppdragstidslinje.tidslinjer
                .filter { (_, tidslinje) ->
                    tidslinje
                        .firstOrNull()
                        ?.second
                        ?.fagområde
                        ?.fagområde == oppdrag.kodeFagomraade
                }.filter { (_, tidslinje) ->
                    tidslinje
                        .firstOrNull()
                        ?.second
                        ?.fagsystemId
                        ?.id == oppdrag.fagsystemId
                }
        return relevante.mapNotNull { (_, tidslinje) ->
            val periode = tidslinje.map { it.first }.omsluttendePeriode() ?: return@mapNotNull null
            periode to tidslinje.map { (_, opplysninger) -> opplysninger.delytelseId }.toSet()
        }
    }

    private fun registrerForekomster(
        oppdrag: Collection<Oppdrag110>,
        periodetype: Periodetype,
        kjedeperioder: (oppdrag: Oppdrag110) -> List<Pair<Periode, Collection<DelytelseId>>>,
    ): List<Oppdrag.Metrikk.Forekomst> {
        val alle = mutableListOf<Oppdrag.Metrikk.Forekomst>()

        oppdrag.forEach { etOppdrag ->
            val fagområde = etOppdrag.kodeFagomraade
            val kjedeperioder = kjedeperioder(etOppdrag)
            val oppdragsperiode = kjedeperioder.map { it.first }.omsluttendePeriode() ?: return@forEach

            etOppdrag.datoStatusFom?.let {
                alle.add(lagForekomst("datoStatusFom", it, oppdragsperiode, periodetype, fagområde))
            }
            etOppdrag.datoForfall?.let {
                alle.add(lagForekomst("datoForfall", it, oppdragsperiode, periodetype, fagområde))
            }
            alle.add(lagForekomst("datoOppdragGjelderFom", etOppdrag.datoOppdragGjelderFom, oppdragsperiode, periodetype, fagområde))
            etOppdrag.ompostering116?.datoOmposterFom?.let {
                alle.add(lagForekomst("datoOmposterFom", it, oppdragsperiode, periodetype, fagområde))
            }
            etOppdrag.avvent118.forEach { avvent ->
                avvent.datoAvventFom?.let {
                    alle.add(lagForekomst("avvent_datoAvventFom", it, oppdragsperiode, periodetype, fagområde))
                }
                avvent.datoAvventTom?.let {
                    alle.add(lagForekomst("avvent_datoAvventTom", it, oppdragsperiode, periodetype, fagområde))
                }
                avvent.datoOverfores?.let {
                    alle.add(lagForekomst("avvent_datoOverfores", it, oppdragsperiode, periodetype, fagområde))
                }
            }

            etOppdrag.oppdragsEnhet120.forEach { enhet ->
                alle.add(lagForekomst("datoEnhetFom", enhet.datoEnhetFom, oppdragsperiode, periodetype, fagområde))
            }
            etOppdrag.tekst140.forEach { tekst ->
                alle.add(lagForekomst("datoTekstFom", tekst.datoTekstFom, oppdragsperiode, periodetype, fagområde))
                tekst.datoTekstTom?.let {
                    alle.add(lagForekomst("datoTekstTom", it, oppdragsperiode, periodetype, fagområde))
                }
            }

            etOppdrag.oppdragsLinje150
                .associateWith { kjedeperioder.firstNotNullOfOrNull { (periode, delytelseIder) -> if (it.delytelseId() in delytelseIder) periode else null } }
                .forEach { (linje, kjedeperiode) ->
                    if (kjedeperiode == null) return@forEach
                    val klassekode = linje.kodeKlassifik
                    linje.datoStatusFom?.let { alle.add(lagForekomst("datoStatusFom", it, kjedeperiode, periodetype, fagområde, klassekode)) }
                    linje.datoKlassifikFom?.let { alle.add(lagForekomst("datoKlassifikFom", it, kjedeperiode, periodetype, fagområde, klassekode)) }
                    linje.datoSkyldnerFom?.let { alle.add(lagForekomst("datoSkyldnerFom", it, kjedeperiode, periodetype, fagområde, klassekode)) }
                    linje.datoUtbetalesTilIdFom?.let { alle.add(lagForekomst("datoUtbetalesTilIdFom", it, kjedeperiode, periodetype, fagområde, klassekode)) }
                    linje.refusjonsinfo156?.datoFom?.let { alle.add(lagForekomst("refusjonsinfo_datoFom", it, kjedeperiode, periodetype, fagområde, klassekode)) }
                    linje.linjeTekst158.forEach { tekst ->
                        alle.add(lagForekomst("datoTekstFom", tekst.datoTekstFom, kjedeperiode, periodetype, fagområde, klassekode))
                        tekst.datoTekstTom?.let { alle.add(lagForekomst("datoTekstTom", it, kjedeperiode, periodetype, fagområde, klassekode)) }
                    }
                    linje.attestant180.forEach { attestant ->
                        attestant.datoUgyldigFom?.let { alle.add(lagForekomst("attestant_datoUgyldigFom", it, kjedeperiode, periodetype, fagområde, klassekode)) }
                    }

                    linje.datoKravhaverFom?.let { alle.add(lagForekomst("datoKravhaverFom", it, kjedeperiode, periodetype, fagområde, klassekode)) }
                    linje.datoKidFom?.let { alle.add(lagForekomst("datoKidFom", it, kjedeperiode, periodetype, fagområde, klassekode)) }
                }
        }

        return alle
    }

    private enum class Periodetype {
        Oppdrag,
        Innsending,
        Linje,
    }

    private fun Collection<Periode>.omsluttendePeriode() =
        when {
            isEmpty() -> null
            any { it is Periode.ÅpenPeriode } -> Periode.ÅpenPeriode(minOf { it.fom })
            else -> Periode.LukketPeriode(minOf { it.fom }, filterIsInstance<Periode.LukketPeriode>().maxOf { it.tom })
        }

    private fun lagForekomst(
        navn: String,
        dato: LocalDate,
        gyldigPeriode: Periode,
        periodetype: Periodetype,
        fagområde: String,
        klassekode: String? = null,
    ) = Oppdrag.Metrikk.Forekomst(
        tags =
            mapOf(
                "datofelt" to navn,
                "nivaa" to if (klassekode == null) "Oppdrag" else "Linje",
                "fagomraade" to fagområde,
                "klassekode" to (klassekode ?: ""),
                "periodetype" to periodetype.name,
                "verdi" to
                    when {
                        dato < gyldigPeriode.fom -> "Foer"
                        dato == gyldigPeriode.fom -> "Start"
                        dato == (gyldigPeriode as? Periode.LukketPeriode)?.tom -> "Slutt"
                        dato in gyldigPeriode -> "I"
                        else -> "Etter"
                    },
            ),
    )
}
