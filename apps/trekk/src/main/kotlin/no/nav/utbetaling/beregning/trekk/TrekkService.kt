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
    ) = dataSource.transaction { session ->
        trekkvedtakHistorikkRepository.insertTrekkvedtak(trekkJson, session, meldingsId)
    }

    fun lagEllerOppdaterTrekkvedtak(trekk: Trekk) {
        val validertTrekk = trekk.valider()
        dataSource.transaction { session ->
            val eksternId = requireNotNull(trekk.trekkvedtakId)
            val eksisterende = trekkvedtakRepository.findByEksternTrekkId(eksternId, session)
            if (eksisterende == null) {
                lagTrekkvedtak(validertTrekk, session)
            } else {
                oppdaterTrekkvedtak(validertTrekk, eksisterende, session)
            }
        }
    }

    private fun lagTrekkvedtak(
        validertTrekk: ValidertTrekk,
        tx: TransactionalSession,
    ) {
        val nyttTrekkvedtak = validertTrekk.trekk
        Log.info("Oppretter nytt trekkvedtak for OS-trekkId: ${nyttTrekkvedtak.trekkvedtakId}")
        val trekkId =
            trekkvedtakRepository.insertTrekkvedtak(nyttTrekkvedtak.toTrekkVedtak(), tx)
                ?: throw IllegalStateException("Kunne ikke opprette trekkvedtak for debitorId: ${nyttTrekkvedtak.debitorId}")

        val endringsplan = endringsplanlegger.planlegg(nyttTrekkvedtak)
        endringsplan.nyePerioder.forEach { periode ->
            trekkperiodeRepository.insertTrekkperiode(
                trekkperiode = periode.toTrekkperiode(trekkId, validertTrekk.satstype),
                session = tx,
            )
        }
        endringsplan.nyeFagomraader.forEach { fagomraade ->
            trekkFagomraadeRepository.insertTrekkFagomraade(
                trekkFagomraade = fagomraade.toTrekkFagomraade(trekkId),
                session = tx,
            )
        }
        Log.info("Trekkvedtak opprettet med id: $trekkId")
    }

    private fun oppdaterTrekkvedtak(
        validertTrekk: ValidertTrekk,
        eksisterendeTrekkvedtak: Trekkvedtak,
        tx: TransactionalSession,
    ) {
        val endretTrekkvedtak = validertTrekk.trekk
        Log.info("Oppdaterer trekkvedtak for OS-trekkId: ${endretTrekkvedtak.trekkvedtakId}")
        val trekkvedtakId = checkNotNull(eksisterendeTrekkvedtak.id)
        val endringsplan = endringsplanlegger.planlegg(endretTrekkvedtak, eksisterendeTrekkvedtak)

        trekkvedtakRepository.updateTrekkvedtak(trekkvedtakId, endretTrekkvedtak.toTrekkVedtak(), tx)
        lagreTrekkperioder(endringsplan, validertTrekk.satstype, trekkvedtakId, tx)
        lagreFagomraader(endringsplan, trekkvedtakId, tx)

        val reberegningPaakrevd = ReberegnEvaluator.erReberegningPaakrevd(eksisterendeTrekkvedtak, validertTrekk)
        if (reberegningPaakrevd) {
            Log.info("Reberegning av trekkvedtak med OS-trekkId ${endretTrekkvedtak.trekkvedtakId} er nødvendig.")
            trekkvedtakRepository.updateTrekkvedtakReberegningstidspkt(trekkvedtakId, tx)
        }
        Log.info("Trekkvedtak med OS-trekkId ${endretTrekkvedtak.trekkvedtakId} endret")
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
