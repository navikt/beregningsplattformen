package no.nav.utbetaling.beregning.trekk.repository

import kotliquery.TransactionalSession
import kotliquery.queryOf

import no.nav.utbetaling.beregning.trekk.domain.Trekkperiode
import no.nav.utbetaling.beregning.trekk.domain.TrekkvedtakId
import no.nav.utbetaling.beregning.trekk.utils.oppdragTidssone

class TrekkperiodeRepository {
    fun insertTrekkperiode(
        trekkperiode: Trekkperiode,
        session: TransactionalSession,
    ): Long =
        checkNotNull(
            session.updateAndReturnGeneratedKey(
                queryOf(
                    """
                    INSERT INTO trekkperiode (
                    trekkvedtak_id,
                    dato_fom,
                    dato_tom,
                    sats,
                    satstype,
                    feil_reg,
                    bruker,
                    tidspkt_reg)
                    VALUES (:trekkvedtakId, :datoFom, :datoTom, :sats, :trekksatstype, :feilReg, :bruker, :tidspktReg)
                    """.trimIndent(),
                    trekkperiode.parametre(),
                ),
            ),
        ) { "Trekkperioden ble ikke opprettet" }

    fun updateTrekkperiode(
        trekkvedtakId: TrekkvedtakId,
        trekkperiode: Trekkperiode,
        session: TransactionalSession,
    ) {
        val antall =
            session.update(
                queryOf(
                    """
                    UPDATE trekkperiode
                    SET
                        sats = :sats,
                        satstype = :trekksatstype,
                        feil_reg = :feilReg,
                        bruker = :bruker,
                        tidspkt_reg = :tidspktReg
                    WHERE trekkvedtak_id = :trekkvedtakId
                    AND dato_fom = :datoFom
                    AND dato_tom IS NOT DISTINCT FROM :datoTom
                    """.trimIndent(),
                    trekkperiode.parametre() + ("trekkvedtakId" to trekkvedtakId.id),
                ),
            )
        check(antall == 1) { "Forventet å oppdatere én trekkperiode, oppdaterte $antall" }
    }

    fun deleteByTrekkvedtakIdAndPeriode(
        trekkvedtakId: TrekkvedtakId,
        periode: Trekkperiode,
        session: TransactionalSession,
    ) {
        val antall =
            session.update(
                queryOf(
                    """
                    DELETE
                    FROM trekkperiode
                    WHERE trekkvedtak_id = :trekkvedtakId
                    AND dato_fom = :datoFom
                    AND dato_tom IS NOT DISTINCT FROM :datoTom
                    """.trimIndent(),
                    mapOf(
                        "trekkvedtakId" to trekkvedtakId.id,
                        "datoFom" to periode.datoFom,
                        "datoTom" to periode.datoTom,
                    ),
                ),
            )
        check(antall == 1) { "Forventet å slette én trekkperiode, slettet $antall" }
    }

    private fun Trekkperiode.parametre(): Map<String, Any?> =
        mapOf(
            "trekkvedtakId" to trekkvedtakId,
            "datoFom" to datoFom,
            "datoTom" to datoTom,
            "sats" to sats,
            "trekksatstype" to satstype.name,
            "feilReg" to feilReg,
            "bruker" to bruker,
            "tidspktReg" to tidspktReg.atZone(oppdragTidssone).toOffsetDateTime(),
        )
}
