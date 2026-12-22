package apps.lab.backend.beregning

import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalDateTime

import apps.lab.backend.api.BeregningRequest
import apps.lab.backend.dto.BeregningstidslinjeDTO
import apps.lab.backend.dto.OppdragstidslinjeDTO
import apps.lab.backend.dto.SkattekortDTO
import libs.beregning.fordeler.SkatteKontekst
import libs.beregningsflyt.Beregningsflyt
import libs.beregningsflyt.Beregningsgrunnlag
import libs.domene.identifikator.Personidentifikator
import libs.domene.skattekort.Forskuddstrekk
import libs.domene.skattekort.ForskuddstrekkType
import libs.domene.skattekort.Skattekort
import libs.oppdrag.Oppdragstidslinje
import libs.tid.Periode

internal sealed interface Beregningsresultat {
    data class Beregnet(
        val oppdragstidslinje: OppdragstidslinjeDTO,
        val beregningstidslinje: BeregningstidslinjeDTO,
    ) : Beregningsresultat

    data class UgyldigOppdrag(
        val feil: Oppdragstidslinjeresultat.Ugyldig,
    ) : Beregningsresultat
}

internal class BeregningService {
    fun beregn(beregningsRequest: BeregningRequest): Beregningsresultat {
        val skattekort = beregningsRequest.skattekort
        val trekkvedtak = beregningsRequest.trekk.tilTrekkvedtak()

        val (oppdragstidslinjeDTO, oppdragstidslinje) =
            when (val resultat = Oppdragstidslinjer.fra(beregningsRequest.xml)) {
                is Oppdragstidslinjeresultat.Ugyldig -> return Beregningsresultat.UgyldigOppdrag(resultat)
                is Oppdragstidslinjeresultat.Gyldig -> resultat.oppdragstidslinjer
            }

        val beregningFom =
            beregningsRequest.fom ?: oppdragstidslinje.firstOrNull()?.first?.fom
                ?: error("Oppdragstidslinje er tom, da må beregningsperiode settes")
        val beregningTom =
            beregningsRequest.tom ?: oppdragstidslinje
                .lastOrNull()
                ?.first
                ?.let { it as? Periode.LukketPeriode }
                ?.tom ?: error("Oppdragstidslinje er tom/ åpen ende, da må beregningsperiode settes")

        val grunnlag =
            Beregningsgrunnlag(
                beregningsperiode = Periode.LukketPeriode(beregningFom, beregningTom),
                oppdragstidslinje = oppdragstidslinje,
                beregningstidspunkt = beregningsRequest.beregningsTidspunkt?.atTime(12, 0) ?: LocalDateTime.now(),
                skatteKontekst =
                    skattekort?.skatteKontekst(
                        personident =
                            requireNotNull(oppdragstidslinje.skattekortGjelder()) {
                                "Oppdragstidslinjen maa ha en entydig personidentifikator for skattekort"
                            }.identifikator,
                    ) ?: SkatteKontekst(null, emptyMap()),
                trekkVedtak = trekkvedtak,
                overføres = LocalDate.now(),
                relaterteBeregninger = emptyList(),
                tilgjengeligFrikortbeløp = skattekort?.tilgjengeligFrikortbeloep() ?: BigDecimal.ZERO,
            )

        val (_, beregninger) = Beregningsflyt().beregn(grunnlag)
        return Beregningsresultat.Beregnet(
            oppdragstidslinje = oppdragstidslinjeDTO,
            beregningstidslinje = BeregningstidslinjeDTO.fra(beregninger),
        )
    }
}

private fun SkattekortDTO.skatteKontekst(personident: String): SkatteKontekst =
    SkatteKontekst(
        skattekort =
            Skattekort(
                personident = personident,
                inntektsaar = inntektsaar,
                kilde = "SYNTETISK",
                identifikator = null,
                utstedtDato = null,
                forskuddsTrekk =
                    forskuddstrekk.map {
                        Forskuddstrekk(
                            typeForskuddsTrekk = it.type,
                            trekkKode = it.trekkode,
                            trekktabell = it.tabellnummer,
                            prosentsats = it.prosentsats,
                            frikortBelop = it.frikortbeloep,
                        )
                    },
            ),
        allokeringer =
            forskuddstrekk
                .mapNotNull { trekk ->
                    trekk.faggruppe?.let { trekk.trekkode to it }
                }.toMap(),
    )

// Motoren har én saldo for hele beregningen, ikke én saldo per forskuddstrekk.
private fun SkattekortDTO.tilgjengeligFrikortbeloep(): BigDecimal =
    forskuddstrekk
        .singleOrNull { it.type == ForskuddstrekkType.FRIKORT }
        ?.frikortbeloep
        ?.toBigDecimal() ?: BigDecimal.ZERO

private fun Oppdragstidslinje.skattekortGjelder(): Personidentifikator? {
    val gjelder = flatMap { (_, opplysninger) -> opplysninger.values.map { it.gjelder?.opplysning } }.distinct()
    return (gjelder.singleOrNull() as? Personidentifikator)?.takeIf { it.identifikator.toLongOrNull() != null }
}
