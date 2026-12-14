package apps.trekk.repository

import apps.trekk.domain.TrekkFagomraade
import apps.trekk.domain.TrekkvedtakId
import apps.trekk.utils.oppdragTidssone
import org.jdbi.v3.core.Handle

class TrekkFagomraadeRepository {
    fun insertTrekkFagomraade(
        trekkFagomraade: TrekkFagomraade,
        handle: Handle,
    ): Long =
        checkNotNull(
            handle
                .createUpdate(
                    """
                    INSERT INTO trekk_i_fagomraade (
                    trekkvedtak_id,
                    fagomraade_kode,
                    tidspkt_reg)
                    VALUES (:trekkvedtakId, :fagomraadeKode, :tidspktReg)
                    """.trimIndent(),
                ).bindMap(
                    mapOf(
                        "trekkvedtakId" to trekkFagomraade.trekkvedtakId,
                        "fagomraadeKode" to trekkFagomraade.fagomraadeKode,
                        "tidspktReg" to trekkFagomraade.tidspktReg.atZone(oppdragTidssone).toOffsetDateTime(),
                    ),
                ).executeAndReturnGeneratedKeys("id")
                .mapTo(Long::class.javaObjectType)
                .findOne()
                .orElse(null),
        ) { "Fagområdet ble ikke opprettet" }

    fun updateTrekkFagomraade(
        trekkvedtakId: TrekkvedtakId,
        trekkFagomraade: TrekkFagomraade,
        handle: Handle,
    ) {
        val antall =
            handle
                .createUpdate(
                    """
                    UPDATE trekk_i_fagomraade
                    SET
                        tidspkt_reg = :tidspktReg
                    WHERE trekkvedtak_id = :trekkvedtakId
                    AND fagomraade_kode = :fagomraadeKode
                    """.trimIndent(),
                ).bindMap(
                    mapOf(
                        "trekkvedtakId" to trekkvedtakId.id,
                        "fagomraadeKode" to trekkFagomraade.fagomraadeKode,
                        "tidspktReg" to trekkFagomraade.tidspktReg.atZone(oppdragTidssone).toOffsetDateTime(),
                    ),
                ).execute()
        check(antall == 1) { "Forventet å oppdatere ett fagområde, oppdaterte $antall" }
    }

    fun deleteByTrekkvedtakIdAndFagomraadeKode(
        trekkvedtakId: TrekkvedtakId,
        fagomraadekode: String,
        handle: Handle,
    ) {
        val antall =
            handle
                .createUpdate(
                    """
                    DELETE
                    FROM trekk_i_fagomraade
                    WHERE trekkvedtak_id = :trekkvedtakId
                    AND fagomraade_kode = :fagomraadeKode
                    """.trimIndent(),
                ).bindMap(
                    mapOf(
                        "trekkvedtakId" to trekkvedtakId.id,
                        "fagomraadeKode" to fagomraadekode,
                    ),
                ).execute()
        check(antall == 1) { "Forventet å slette ett fagområde, slettet $antall" }
    }
}
