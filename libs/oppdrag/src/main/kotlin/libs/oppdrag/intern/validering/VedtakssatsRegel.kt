package libs.oppdrag.intern.validering

import java.math.BigDecimal.ZERO

import libs.oppdrag.Fagområde
import libs.oppdrag.xml.Oppdrag110
import libs.oppdrag.xml.TfradragTillegg

internal class VedtakssatsRegel(
    oppdrag: Oppdrag110,
) : Valideringsregel {
    private val fagområde = Fagområde(oppdrag.kodeFagomraade)
    private val linjer = oppdrag.oppdragsLinje150

    override val feil =
        if (fagområde in måSetteVedtakssats) {
            linjer
                .flatMap { linje ->
                    buildSet {
                        if (linje.vedtakssats157 == null) {
                            add("oppdrags-linje-150 med delytelseId ${linje.delytelseId} mangler vedtakssats157. Det må settes for fagområde ${fagområde.fagområde}")
                        } else {
                            if (linje.vedtakssats157.vedtakssats < ZERO) add("oppdrags-linje-150 med delytelseId ${linje.delytelseId} har negativ vedtakssats")
                            if (linje.vedtakssats157.vedtakssats < linje.sats) add("oppdrags-linje-150 med delytelseId ${linje.delytelseId} har vedtakssats lave enn sats")
                            if (linje.fradragTillegg == TfradragTillegg.F) add("oppdrags-linje-150 med delytelseId ${linje.delytelseId} har vedtakssats og fradrag. Dette kan ikke kombineres")
                        }
                    }
                }.toSet()
        } else {
            linjer
                .filter { it.vedtakssats157 != null }
                .map { "oppdrags-linje-150 med delytelseId ${it.delytelseId} har vedtakssats157. Det kan ikke settes for fagområde ${fagområde.fagområde}" }
                .toSet()
        }

    private companion object {
        private val måSetteVedtakssats = setOf(Fagområde("DP"), Fagområde("AAP"))
    }
}
