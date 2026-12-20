package libs.beregningsflyt.testhjelpere

import java.math.BigDecimal

import libs.domene.identifikator.Personidentifikator
import libs.domene.identifikator.UtbetalesTil
import libs.oppdrag.Avventingsårsak
import libs.oppdrag.BrukKjøreplan
import libs.oppdrag.DelytelseId
import libs.oppdrag.Fagområde
import libs.oppdrag.FagsystemId
import libs.oppdrag.Kidnummer
import libs.oppdrag.Opplysning
import libs.oppdrag.Opplysninger
import libs.oppdrag.SaksbehandlerId
import libs.oppdrag.Sats
import libs.oppdrag.Satstype
import libs.oppdrag.Status
import libs.oppdrag.YtelseKlassekode
import libs.tid.DefaultTidslinjesamling
import libs.tid.Periode
import libs.tid.Tidslinje

private val saksbehandler = SaksbehandlerId("Z999999")

private fun <T> opplysning(verdi: T) = Opplysning(saksbehandler, verdi)

fun opplysninger(
    fagområde: String = "TEST",
    fagsystemId: String = "fagsystem-1",
    delytelseId: String = "delytelse-1",
    utbetalesTil: UtbetalesTil? = null,
    kidnummer: String? = null,
    avventingsårsak: Avventingsårsak? = null,
) = Opplysninger(
    fagområde = Fagområde(fagområde),
    fagsystemId = FagsystemId(fagsystemId),
    delytelseId = DelytelseId(delytelseId),
    refDelytelseId = null,
    gjelder = opplysning(Personidentifikator("12345678910")),
    utbetalesTil = utbetalesTil?.let(::opplysning),
    sats = opplysning(Sats(BigDecimal("1000"), Satstype.Månedssats)),
    vedtakssats = null,
    skyldner = null,
    refunderesTil = null,
    maksdato = null,
    søknadstype = null,
    henvisning = null,
    stønadId = null,
    forfall = null,
    utbetalingsfrekvens = null,
    avventingsårsak = avventingsårsak?.let(::opplysning),
    kidnummer = kidnummer?.let { opplysning(Kidnummer(it)) },
    status = opplysning(Status.Aktiv),
    bostedsenhet = null,
    behandlendeEnhet = null,
    vedtakId = null,
    brukKjøreplan = opplysning(BrukKjøreplan.Ja),
    ompostering = null,
    ytelseKlassekode = opplysning(YtelseKlassekode("KLASSE")),
)

fun oppdragstidslinje(vararg linjer: Pair<Periode, Opplysninger>) =
    DefaultTidslinjesamling(
        linjer.withIndex().associate { (indeks, linje) ->
            indeks to Tidslinje.Builder<Opplysninger>().periode(linje.first, linje.second).build()
        },
    )
