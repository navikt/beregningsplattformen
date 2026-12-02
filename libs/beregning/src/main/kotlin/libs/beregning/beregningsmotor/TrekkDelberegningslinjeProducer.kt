package libs.beregning.beregningsmotor

import java.math.BigDecimal
import java.math.RoundingMode

import libs.beregning.BeregningsBeloep
import libs.beregning.DelberegningType
import libs.beregning.Delberegningslinje
import libs.beregning.EkstraInfo
import libs.beregning.EkstraInfo.Reasons.TREKK
import libs.beregning.EkstraInfo.Reasons.TREKK_MAANED_HALVERING
import libs.beregning.EkstraInfoDsl.verdi
import libs.beregning.Kapasitet
import libs.beregning.TekstEkstraInfo
import libs.beregning.dataklasser.Satstype
import libs.beregning.fordeler.OppdragDelperiode
import libs.beregning.fordeler.TrekkvedtakForBeregning
import libs.beregning.trekk.TrekkAlt

class TrekkDelberegningslinjeProducer {
    fun make(
        trekkvedtak: TrekkvedtakForBeregning,
        delperiode: OppdragDelperiode,
        trekkgrunnlag: BigDecimal,
        satsBegrensetTrekk: BeregningsBeloep,
        kapasitet: Kapasitet,
        ekstraInfo: List<EkstraInfo> = emptyList(),
        halverMaanedssats: Boolean,
    ): Delberegningslinje {
        val trekkalternativ = if (trekkvedtak.erSaldoTrekk()) TrekkAlt.SAL else TrekkAlt.LOP
        val nyEkstraInfo =
            buildSet<EkstraInfo> {
                add(
                    TekstEkstraInfo(
                        TREKK,
                        mapOf(
                            "kode" verdi trekkvedtak.trekktypeKode,
                            "sats" verdi trekkvedtak.trekkperiode.sats,
                            "saldo" verdi trekkvedtak.belopSaldo,
                            "redusererSkattegrunnlag" verdi trekkvedtak.trekktype.reduserSkattegr,
                            "alternativ" verdi trekkalternativ,
                            "datoFom" verdi trekkvedtak.trekkperiode.periode.fom,
                            "datoTom" verdi trekkvedtak.trekkperiode.periode.tom,
                            "trekkgrunnlag" verdi trekkgrunnlag,
                            "kapasitet" verdi kapasitet.sum,
                        ),
                    ),
                )
                if (halverMaanedssats) {
                    add(
                        TekstEkstraInfo(
                            grunn = TREKK_MAANED_HALVERING,
                            verdier =
                                mapOf(
                                    "opprinneligSats" verdi trekkvedtak.trekkperiode.sats,
                                    "halvertSats" verdi trekkvedtak.trekkperiode.sats.divide(BigDecimal(2), 0, RoundingMode.HALF_UP),
                                ),
                        ),
                    )
                }
                addAll(ekstraInfo)
            }

        return Delberegningslinje.create(
            periode = delperiode.periode,
            type = DelberegningType.TREKK,
            kilde = satsBegrensetTrekk,
            ekstraInfo = nyEkstraInfo,
            kapasitet = kapasitet,
            satstype = if (trekkvedtak.erSaldoTrekk()) Satstype.SAL else Satstype.LOP,
            sats = trekkvedtak.trekkperiode.sats,
            trekkvedtakId = trekkvedtak.id,
        )
    }
}
