package apps.trekk.utils

import apps.trekk.domain.SatsType
import apps.trekk.domain.TrekkFagomraade
import apps.trekk.domain.Trekkperiode
import apps.trekk.domain.Trekkstatus
import apps.trekk.domain.Trekkvedtak
import apps.trekk.dto.Fagomraade
import apps.trekk.dto.Fagomraader
import apps.trekk.dto.Periode
import apps.trekk.dto.Perioder
import apps.trekk.dto.Trekk

object TrekkConverter {
    fun Trekk.toTrekkVedtak(): Trekkvedtak =
        Trekkvedtak(
            eksternTrekkId = requireNotNull(trekkvedtakId) { "Ekstern trekk-ID mangler" },
            trekktypeKode = kodeTrekktype,
            kodeTrekkAlternativ = kodeTrekkAlternativ,
            kreditorIdTss = kreditorIdTss,
            kreditorTrekkId = kreditorTrekkId,
            kreditorRef = kreditorRef,
            kreditorKid = kreditorKid,
            debitorId = debitorId,
            belopSaldo = belopSaldo,
            datoPriFom = datoPriFom,
            gyldigTom = datoGyldigTom,
            ansvarligEnhet = enhet.orEmpty(),
            kilde = kilde,
            trekkstatus = trekkstatus?.let { Trekkstatus.fromString(it) } ?: Trekkstatus.LOPE,
            bruker = brukerId,
            tidspktReg = tidsPktReg,
        )

    fun Fagomraade.toTrekkFagomraade(trekkvedtakId: Long): TrekkFagomraade =
        TrekkFagomraade(
            trekkvedtakId = trekkvedtakId,
            fagomraadeKode = kodeFagomraade,
            tidspktReg = tidsPktRegFagomraade,
        )

    fun Periode.toTrekkperiode(
        trekkvedtakId: Long,
        satstype: SatsType,
    ): Trekkperiode =
        Trekkperiode(
            trekkvedtakId = trekkvedtakId,
            datoFom = periodeFomDato,
            datoTom = periodeTomDato,
            sats = requireNotNull(sats) { "Sats mangler i trekkperioden" },
            satstype = satstype,
            bruker = brukerIdPeriode,
            tidspktReg = tidsPktRegPeriode,
        )

    fun Trekkvedtak.toTrekk(): Trekk =
        Trekk(
            id = id?.id,
            trekkvedtakId = eksternTrekkId,
            kodeTrekktype = trekktypeKode,
            kreditorIdTss = kreditorIdTss,
            kreditorTrekkId = kreditorTrekkId,
            kreditorRef = kreditorRef,
            kreditorKid = kreditorKid,
            debitorId = debitorId,
            kodeTrekkAlternativ = kodeTrekkAlternativ,
            belopSaldo = belopSaldo,
            datoPriFom = datoPriFom,
            datoGyldigTom = gyldigTom,
            trekkstatus = trekkstatus.name,
            enhet = ansvarligEnhet,
            kilde = kilde,
            brukerId = bruker,
            tidsPktReg = tidspktReg,
            fagomraader =
                Fagomraader(
                    fagomraade =
                        fagomraader
                            .map {
                                Fagomraade(
                                    kodeFagomraade = it.fagomraadeKode,
                                    feilRegFagomraade = "N",
                                    tidsPktRegFagomraade = it.tidspktReg,
                                )
                            },
                ),
            perioder =
                Perioder(
                    periode =
                        trekkperioder
                            .map {
                                Periode(
                                    periodeFomDato = it.datoFom,
                                    periodeTomDato = it.datoTom,
                                    sats = it.sats,
                                    feilRegPeriode = "N",
                                    brukerIdPeriode = it.bruker,
                                    tidsPktRegPeriode = it.tidspktReg,
                                )
                            },
                ),
        )
}
