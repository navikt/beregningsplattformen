package no.nav.utbetaling.beregning.trekk.repository

import org.jdbi.v3.core.Handle

import no.nav.utbetaling.beregning.trekk.domain.Trekkperiode
import no.nav.utbetaling.beregning.trekk.domain.TrekkvedtakId
import no.nav.utbetaling.beregning.trekk.utils.oppdragTidssone

class TrekkperiodeRepository {
    fun insertTrekkperiode(
        trekkperiode: Trekkperiode,
        session: Handle,
    ): Long =
        checkNotNull(
            session
                .createUpdate(
                    """
                    INSERT INTO trekkperiode (
                    trekkvedtak_id,
                    dato_fom,
                    dato_tom,
                    sats,
                    satstype,
                    bruker,
                    tidspkt_reg)
                    VALUES (:trekkvedtakId, :datoFom, :datoTom, :sats, :trekksatstype, :bruker, :tidspktReg)
                    """.trimIndent(),
                ).bindMap(trekkperiode.parametre())
                .executeAndReturnGeneratedKeys("id")
                .mapTo(Long::class.javaObjectType)
                .findOne()
                .orElse(null),
        ) { "Trekkperioden ble ikke opprettet" }

    fun updateTrekkperiode(
        trekkvedtakId: TrekkvedtakId,
        trekkperiode: Trekkperiode,
        session: Handle,
    ) {
        val antall =
            session
                .createUpdate(
                    """
                    UPDATE trekkperiode
                    SET
                        dato_tom = :datoTom,
                        sats = :sats,
                        satstype = :trekksatstype,
                        bruker = :bruker,
                        tidspkt_reg = :tidspktReg
                    WHERE trekkvedtak_id = :trekkvedtakId
                    AND dato_fom = :datoFom
                    """.trimIndent(),
                ).bindMap(trekkperiode.parametre() + ("trekkvedtakId" to trekkvedtakId.id))
                .execute()
        check(antall == 1) { "Forventet å oppdatere én trekkperiode, oppdaterte $antall" }
    }

    fun deleteByTrekkvedtakIdAndPeriode(
        trekkvedtakId: TrekkvedtakId,
        periode: Trekkperiode,
        session: Handle,
    ) {
        val antall =
            session
                .createUpdate(
                    """
                    DELETE
                    FROM trekkperiode
                    WHERE trekkvedtak_id = :trekkvedtakId
                    AND dato_fom = :datoFom
                    AND dato_tom IS NOT DISTINCT FROM :datoTom
                    """.trimIndent(),
                ).bindMap(
                    mapOf(
                        "trekkvedtakId" to trekkvedtakId.id,
                        "datoFom" to periode.datoFom,
                        "datoTom" to periode.datoTom,
                    ),
                ).execute()
        check(antall == 1) { "Forventet å slette én trekkperiode, slettet $antall" }
    }

    private fun Trekkperiode.parametre(): Map<String, Any?> =
        mapOf(
            "trekkvedtakId" to trekkvedtakId,
            "datoFom" to datoFom,
            "datoTom" to datoTom,
            "sats" to sats,
            "trekksatstype" to satstype.name,
            "bruker" to bruker,
            "tidspktReg" to tidspktReg.atZone(oppdragTidssone).toOffsetDateTime(),
        )
}
