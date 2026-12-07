package no.nav.utbetaling.beregning.trekk

import javax.sql.DataSource

import kotliquery.TransactionalSession

import no.nav.utbetaling.beregning.log.Log
import no.nav.utbetaling.beregning.trekk.domain.SatsType
import no.nav.utbetaling.beregning.trekk.domain.Trekkvedtak
import no.nav.utbetaling.beregning.trekk.domain.TrekkvedtakId
import no.nav.utbetaling.beregning.trekk.dto.Trekk
import no.nav.utbetaling.beregning.trekk.repository.TrekkFagomraadeRepository
import no.nav.utbetaling.beregning.trekk.repository.TrekkperiodeRepository
import no.nav.utbetaling.beregning.trekk.repository.TrekkvedtakHistorikkRepository
import no.nav.utbetaling.beregning.trekk.repository.TrekkvedtakRepository
import no.nav.utbetaling.beregning.trekk.utils.SqlUtils.transaction
import no.nav.utbetaling.beregning.trekk.utils.TrekkConverter.toTrekkFagomraade
import no.nav.utbetaling.beregning.trekk.utils.TrekkConverter.toTrekkVedtak
import no.nav.utbetaling.beregning.trekk.utils.TrekkConverter.toTrekkperiode

class TrekkService(
    private val dataSource: DataSource,
    private val trekkvedtakHistorikkRepository: TrekkvedtakHistorikkRepository = TrekkvedtakHistorikkRepository(),
    private val trekkvedtakRepository: TrekkvedtakRepository = TrekkvedtakRepository(),
    private val trekkperiodeRepository: TrekkperiodeRepository = TrekkperiodeRepository(),
    private val trekkFagomraadeRepository: TrekkFagomraadeRepository = TrekkFagomraadeRepository(),
) {
    private val endringsplanlegger = TrekkvedtakEndringsplanlegger()

    fun lagreTrekkvedtakBevis(
        trekkJson: String,
        meldingsId: String? = null,
    ): Long =
        dataSource.transaction { session ->
            trekkvedtakHistorikkRepository.insertTrekkvedtak(trekkJson, session, meldingsId)
        }

    fun lagEllerOppdaterTrekkvedtak(
        trekk: Trekk,
        trekkBevisId: Long,
    ) {
        val validertTrekk = trekk.valider()
        dataSource.transaction { session ->
            val eksternId = requireNotNull(validertTrekk.trekk.trekkvedtakId)
            val eksisterendeTrekk = trekkvedtakRepository.findByEksternTrekkId(eksternId, session)
            val trekkvedtakId =
                if (eksisterendeTrekk == null) {
                    lagTrekkvedtak(validertTrekk, session)
                } else {
                    oppdaterTrekkvedtak(validertTrekk, eksisterendeTrekk, session)
                }
            trekkvedtakHistorikkRepository.updateTrekkvedtakHistorikkWithTrekkvedtakId(trekkBevisId, trekkvedtakId, session)
        }
        Log.info("Trekkvedtak med OS-trekkId ${validertTrekk.trekk.trekkvedtakId} lagret")
    }

    private fun lagTrekkvedtak(
        validertTrekk: ValidertTrekk,
        tx: TransactionalSession,
    ): TrekkvedtakId {
        val nyttTrekkvedtak = validertTrekk.trekk
        Log.info("Oppretter nytt trekkvedtak for OS-trekkId: ${nyttTrekkvedtak.trekkvedtakId}")
        val trekkId =
            checkNotNull(trekkvedtakRepository.insertTrekkvedtak(nyttTrekkvedtak.toTrekkVedtak(), tx)) {
                "Kunne ikke opprette trekkvedtak for OS-trekkId: ${nyttTrekkvedtak.trekkvedtakId}"
            }

        nyttTrekkvedtak.perioder.periode.filter { it.feilRegPeriode == "N" }.forEach { periode ->
            trekkperiodeRepository.insertTrekkperiode(
                trekkperiode = periode.toTrekkperiode(trekkId, validertTrekk.satstype),
                session = tx,
            )
        }
        nyttTrekkvedtak.fagomraader.fagomraade.filter { it.feilRegFagomraade == "N" }.forEach { fagomraade ->
            trekkFagomraadeRepository.insertTrekkFagomraade(
                trekkFagomraade = fagomraade.toTrekkFagomraade(trekkId),
                session = tx,
            )
        }
        return TrekkvedtakId(trekkId)
    }

    private fun oppdaterTrekkvedtak(
        validertTrekk: ValidertTrekk,
        eksisterendeTrekkvedtak: Trekkvedtak,
        tx: TransactionalSession,
    ): TrekkvedtakId {
        val endretTrekkvedtak = validertTrekk.trekk
        Log.info("Oppdaterer trekkvedtak for OS-trekkId: ${endretTrekkvedtak.trekkvedtakId}")
        val trekkvedtakId = checkNotNull(eksisterendeTrekkvedtak.id)
        val endringsplan = endringsplanlegger.planlegg(endretTrekkvedtak, eksisterendeTrekkvedtak)

        trekkvedtakRepository.updateTrekkvedtak(trekkvedtakId, endretTrekkvedtak.toTrekkVedtak(), tx)
        lagreTrekkperioder(endringsplan, validertTrekk.satstype, trekkvedtakId, tx)
        lagreFagomraader(endringsplan, trekkvedtakId, tx)

        val reberegningKvalifisert = ReberegnEvaluator.erReberegningKvalifisert(eksisterendeTrekkvedtak, validertTrekk)
        if (reberegningKvalifisert) {
            Log.info("Reberegning av trekkvedtak med OS-trekkId ${endretTrekkvedtak.trekkvedtakId} kan være nødvendig.")
            trekkvedtakRepository.updateTrekkvedtakReberegningstidspkt(trekkvedtakId, tx)
        }
        return trekkvedtakId
    }

    private fun lagreTrekkperioder(
        endringsplan: TrekkvedtakEndringsplan,
        satstype: SatsType,
        trekkvedtakId: TrekkvedtakId,
        session: TransactionalSession,
    ) {
        endringsplan.fjernedePerioder.forEach { periode ->
            trekkperiodeRepository.deleteByTrekkvedtakIdAndPeriode(
                trekkvedtakId = trekkvedtakId,
                periode = periode,
                session = session,
            )
        }
        endringsplan.nyePerioder.forEach { periode ->
            trekkperiodeRepository.insertTrekkperiode(
                trekkperiode = periode.toTrekkperiode(trekkvedtakId.id, satstype),
                session = session,
            )
        }
        endringsplan.oppdatertePerioder.forEach { periode ->
            trekkperiodeRepository.updateTrekkperiode(
                trekkvedtakId = trekkvedtakId,
                trekkperiode = periode.toTrekkperiode(trekkvedtakId.id, satstype),
                session = session,
            )
        }
    }

    private fun lagreFagomraader(
        endringsplan: TrekkvedtakEndringsplan,
        trekkvedtakId: TrekkvedtakId,
        session: TransactionalSession,
    ) {
        endringsplan.nyeFagomraader.forEach { fagomraade ->
            trekkFagomraadeRepository.insertTrekkFagomraade(
                trekkFagomraade = fagomraade.toTrekkFagomraade(trekkvedtakId.id),
                session = session,
            )
        }
        endringsplan.oppdaterteFagomraader.forEach { fagomraade ->
            trekkFagomraadeRepository.updateTrekkFagomraade(
                trekkvedtakId = trekkvedtakId,
                trekkFagomraade = fagomraade.toTrekkFagomraade(trekkvedtakId.id),
                session = session,
            )
        }
        endringsplan.fjernedeFagomraader.forEach { fagomraade ->
            trekkFagomraadeRepository.deleteByTrekkvedtakIdAndFagomraadeKode(
                trekkvedtakId = trekkvedtakId,
                fagomraadekode = fagomraade.fagomraadeKode,
                session = session,
            )
        }
    }
}
