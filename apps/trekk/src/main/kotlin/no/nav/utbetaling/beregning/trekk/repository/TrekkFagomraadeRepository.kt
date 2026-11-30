package no.nav.utbetaling.beregning.trekk.repository

import kotliquery.TransactionalSession
import kotliquery.queryOf

import no.nav.utbetaling.beregning.trekk.domain.TrekkFagomraade
import no.nav.utbetaling.beregning.trekk.domain.TrekkvedtakId
import no.nav.utbetaling.beregning.trekk.utils.oppdragTidssone

class TrekkFagomraadeRepository {
    fun insertTrekkFagomraade(
        trekkFagomraade: TrekkFagomraade,
        session: TransactionalSession,
    ): Long =
        checkNotNull(
            session.updateAndReturnGeneratedKey(
                queryOf(
                    """
                    INSERT INTO trekk_i_fagomraade (
                    trekkvedtak_id,
                    fagomraade_kode,
                    aktiv,
                    tidspkt_reg)
                    VALUES (:trekkvedtakId, :fagomraadeKode, :aktiv, :tidspktReg)
                    """.trimIndent(),
                    mapOf(
                        "trekkvedtakId" to trekkFagomraade.trekkvedtakId,
                        "fagomraadeKode" to trekkFagomraade.fagomraadeKode,
                        "aktiv" to trekkFagomraade.aktiv,
                        "tidspktReg" to trekkFagomraade.tidspktReg.atZone(oppdragTidssone).toOffsetDateTime(),
                    ),
                ),
            ),
        ) { "Fagområdet ble ikke opprettet" }

    fun updateTrekkFagomraade(
        trekkvedtakId: TrekkvedtakId,
        trekkFagomraade: TrekkFagomraade,
        session: TransactionalSession,
    ) {
        val antall =
            session.update(
                queryOf(
                    """
                    UPDATE trekk_i_fagomraade
                    SET
                        aktiv = :aktiv,
                        tidspkt_reg = :tidspktReg
                    WHERE trekkvedtak_id = :trekkvedtakId
                    AND fagomraade_kode = :fagomraadeKode
                    """.trimIndent(),
                    mapOf(
                        "trekkvedtakId" to trekkvedtakId.id,
                        "fagomraadeKode" to trekkFagomraade.fagomraadeKode,
                        "aktiv" to trekkFagomraade.aktiv,
                        "tidspktReg" to trekkFagomraade.tidspktReg.atZone(oppdragTidssone).toOffsetDateTime(),
                    ),
                ),
            )
        check(antall == 1) { "Forventet å oppdatere ett fagområde, oppdaterte $antall" }
    }

    fun deleteByTrekkvedtakIdAndFagomraadeKode(
        trekkvedtakId: TrekkvedtakId,
        fagomraadekode: String,
        session: TransactionalSession,
    ) {
        val antall =
            session.update(
                queryOf(
                    """
                    DELETE
                    FROM trekk_i_fagomraade
                    WHERE trekkvedtak_id = :trekkvedtakId
                    AND fagomraade_kode = :fagomraadeKode
                    """.trimIndent(),
                    mapOf(
                        "trekkvedtakId" to trekkvedtakId.id,
                        "fagomraadeKode" to fagomraadekode,
                    ),
                ),
            )
        check(antall == 1) { "Forventet å slette ett fagområde, slettet $antall" }
    }
}
