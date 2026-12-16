package apps.trekk

import java.time.Clock
import java.time.LocalDate
import javax.sql.DataSource

import apps.trekk.api.TrekkFagomraadeResponse
import apps.trekk.api.TrekkVedtakResponse
import apps.trekk.api.TrekkperiodeResponse
import apps.trekk.domain.SatsType
import apps.trekk.domain.Trekkvedtak
import apps.trekk.domain.TrekkvedtakId
import apps.trekk.dto.Trekk
import apps.trekk.jobb.BehandleTrekkmeldingJobb
import apps.trekk.repository.TrekkFagomraadeRepository
import apps.trekk.repository.TrekkperiodeRepository
import apps.trekk.repository.TrekkvedtakHistorikkRepository
import apps.trekk.repository.TrekkvedtakRepository
import apps.trekk.utils.TrekkConverter.toTrekkFagomraade
import apps.trekk.utils.TrekkConverter.toTrekkVedtak
import apps.trekk.utils.TrekkConverter.toTrekkperiode
import apps.trekk.utils.oppdragTidssone
import libs.log.open
import org.jdbi.v3.core.Handle

import no.nav.beregning.jobb.JobbRepository
import no.nav.beregning.jobb.Jobbinput

class TrekkService(
    private val dataSource: DataSource,
    private val trekkvedtakHistorikkRepository: TrekkvedtakHistorikkRepository = TrekkvedtakHistorikkRepository(),
    private val trekkvedtakRepository: TrekkvedtakRepository = TrekkvedtakRepository(),
    private val trekkperiodeRepository: TrekkperiodeRepository = TrekkperiodeRepository(),
    private val trekkFagomraadeRepository: TrekkFagomraadeRepository = TrekkFagomraadeRepository(),
    private val clock: Clock = Clock.system(oppdragTidssone),
) {
    private val transactionProvider = TransactionProvider(dataSource)
    private val endringsplanlegger = TrekkvedtakEndringsplanlegger()

    fun hentTrekkForBruker(fodselsnummer: String): List<TrekkVedtakResponse> =
        transactionProvider.transaction(readOnly = true) { session ->
            trekkvedtakRepository
                .findGjeldendeForDebitor(fodselsnummer, LocalDate.now(clock), session)
                .map { vedtak ->
                    TrekkVedtakResponse(
                        id = checkNotNull(vedtak.id).id,
                        eksternTrekkId = vedtak.eksternTrekkId,
                        trekktypeKode = vedtak.trekktypeKode,
                        belopSaldo = vedtak.belopSaldo,
                        gyldigTom = vedtak.gyldigTom,
                        datoPriFom = vedtak.datoPriFom,
                        trekkperioder =
                            vedtak.trekkperioder.map { periode ->
                                TrekkperiodeResponse(
                                    datoFom = periode.datoFom,
                                    datoTom = periode.datoTom,
                                    sats = periode.sats,
                                    satstype = periode.satstype.name,
                                )
                            },
                        fagomraader = vedtak.fagomraader.map { fagomraade -> TrekkFagomraadeResponse(fagomraade.fagomraadeKode) },
                    )
                }
        }

    fun lagreTrekkvedtakBevis(
        trekkJson: String,
        meldingsId: String? = null,
    ): Long =
        transactionProvider.transaction(readOnly = false) { session ->
            trekkvedtakHistorikkRepository.insertTrekkvedtak(trekkJson, session, meldingsId)
        }

    fun lagreTrekkvedtakBevisOgJobb(
        trekkJson: String,
        meldingsId: String,
    ) {
        transactionProvider.transaction(readOnly = false) { session ->
            val bevisId = trekkvedtakHistorikkRepository.insertNyttTrekkvedtak(trekkJson, session, meldingsId)
            if (bevisId != null) {
                JobbRepository(session).leggTil(Jobbinput(BehandleTrekkmeldingJobb.TYPE, bevisId.toString()))
            }
        }
    }

    internal fun hentTrekkbevismelding(
        trekkBevisId: Long,
        transaksjon: Handle,
    ): String? = trekkvedtakHistorikkRepository.hentTrekkvedtak(trekkBevisId, transaksjon)

    fun lagEllerOppdaterTrekkvedtak(
        trekk: Trekk,
        trekkBevisId: Long,
    ) {
        transactionProvider.transaction(readOnly = false) { transaksjon ->
            lagEllerOppdaterTrekkvedtak(trekk, trekkBevisId, transaksjon)
        }
    }

    internal fun lagEllerOppdaterTrekkvedtak(
        trekk: Trekk,
        trekkBevisId: Long,
        transaksjon: Handle,
    ) {
        val validertTrekk = trekk.valider()
        val eksternId = requireNotNull(validertTrekk.trekk.trekkvedtakId)
        val kobletVedtakId = trekkvedtakHistorikkRepository.laasOgHentKobletVedtak(trekkBevisId, transaksjon)
        val eksisterendeTrekk = trekkvedtakRepository.findByEksternTrekkId(eksternId, transaksjon)
        if (kobletVedtakId != null) {
            check(kobletVedtakId == eksisterendeTrekk?.id) { "Trekkbeviset er koblet til et annet vedtak" }
            return
        }
        val trekkvedtakId =
            if (eksisterendeTrekk == null) {
                lagTrekkvedtak(validertTrekk, transaksjon)
            } else {
                oppdaterTrekkvedtak(validertTrekk, eksisterendeTrekk, transaksjon)
            }
        trekkvedtakHistorikkRepository.updateTrekkvedtakHistorikkWithTrekkvedtakId(trekkBevisId, trekkvedtakId, transaksjon)
    }

    private fun lagTrekkvedtak(
        validertTrekk: ValidertTrekk,
        tx: Handle,
    ): TrekkvedtakId {
        val nyttTrekkvedtak = validertTrekk.trekk
        open.info("Oppretter nytt trekkvedtak for OS-trekkId: ${nyttTrekkvedtak.trekkvedtakId}")
        val trekkId =
            checkNotNull(trekkvedtakRepository.insertTrekkvedtak(nyttTrekkvedtak.toTrekkVedtak(), tx)) {
                "Kunne ikke opprette trekkvedtak for OS-trekkId: ${nyttTrekkvedtak.trekkvedtakId}"
            }

        val trekkvedtakId = TrekkvedtakId(trekkId)
        val endringsplan = endringsplanlegger.planlegg(nyttTrekkvedtak)
        lagreTrekkperioder(endringsplan, validertTrekk.satstype, trekkvedtakId, tx)
        lagreFagomraader(endringsplan, trekkvedtakId, tx)
        return trekkvedtakId
    }

    private fun oppdaterTrekkvedtak(
        validertTrekk: ValidertTrekk,
        eksisterendeTrekkvedtak: Trekkvedtak,
        tx: Handle,
    ): TrekkvedtakId {
        val endretTrekkvedtak = validertTrekk.trekk
        open.info("Oppdaterer trekkvedtak for OS-trekkId: ${endretTrekkvedtak.trekkvedtakId}")
        val trekkvedtakId = checkNotNull(eksisterendeTrekkvedtak.id)
        val endringsplan = endringsplanlegger.planlegg(endretTrekkvedtak, eksisterendeTrekkvedtak)

        trekkvedtakRepository.updateTrekkvedtak(trekkvedtakId, endretTrekkvedtak.toTrekkVedtak(), tx)
        lagreTrekkperioder(endringsplan, validertTrekk.satstype, trekkvedtakId, tx)
        lagreFagomraader(endringsplan, trekkvedtakId, tx)

        val reberegningKvalifisert = ReberegnEvaluator.erReberegningKvalifisert(eksisterendeTrekkvedtak, validertTrekk)
        if (reberegningKvalifisert) {
            open.info("Reberegning av trekkvedtak med OS-trekkId ${endretTrekkvedtak.trekkvedtakId} kan være nødvendig.")
            trekkvedtakRepository.updateTrekkvedtakReberegningstidspkt(trekkvedtakId, tx)
        }
        return trekkvedtakId
    }

    private fun lagreTrekkperioder(
        endringsplan: TrekkvedtakEndringsplan,
        satstype: SatsType,
        trekkvedtakId: TrekkvedtakId,
        handle: Handle,
    ) {
        endringsplan.fjernedePerioder.forEach { periode ->
            trekkperiodeRepository.deleteByTrekkvedtakIdAndPeriode(
                trekkvedtakId = trekkvedtakId,
                periode = periode,
                handle = handle,
            )
        }
        endringsplan.nyePerioder.forEach { periode ->
            trekkperiodeRepository.insertTrekkperiode(
                trekkperiode = periode.toTrekkperiode(trekkvedtakId.id, satstype),
                handle = handle,
            )
        }
        endringsplan.oppdatertePerioder.forEach { periode ->
            trekkperiodeRepository.updateTrekkperiode(
                trekkvedtakId = trekkvedtakId,
                trekkperiode = periode.toTrekkperiode(trekkvedtakId.id, satstype),
                handle = handle,
            )
        }
    }

    private fun lagreFagomraader(
        endringsplan: TrekkvedtakEndringsplan,
        trekkvedtakId: TrekkvedtakId,
        handle: Handle,
    ) {
        endringsplan.nyeFagomraader.forEach { fagomraade ->
            trekkFagomraadeRepository.insertTrekkFagomraade(
                trekkFagomraade = fagomraade.toTrekkFagomraade(trekkvedtakId.id),
                handle = handle,
            )
        }
        endringsplan.oppdaterteFagomraader.forEach { fagomraade ->
            trekkFagomraadeRepository.updateTrekkFagomraade(
                trekkvedtakId = trekkvedtakId,
                trekkFagomraade = fagomraade.toTrekkFagomraade(trekkvedtakId.id),
                handle = handle,
            )
        }
        endringsplan.fjernedeFagomraader.forEach { fagomraade ->
            trekkFagomraadeRepository.deleteByTrekkvedtakIdAndFagomraadeKode(
                trekkvedtakId = trekkvedtakId,
                fagomraadekode = fagomraade.fagomraadeKode,
                handle = handle,
            )
        }
    }
}
