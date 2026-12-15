package apps.trekk.repository

import apps.trekk.domain.TrekkvedtakId
import org.jdbi.v3.core.Handle

class TrekkvedtakHistorikkRepository {
    fun insertTrekkvedtak(
        trekkvedtak: String,
        handle: Handle,
        meldingsId: String? = null,
    ): Long {
        val id =
            handle
                .createUpdate(
                    """
                    INSERT INTO trekkvedtak_historikk (
                        trekkvedtak,
                        jms_melding_id,
                        tidspkt_reg
                    ) 
                    VALUES (:trekkvedtak, :meldingsId, CURRENT_TIMESTAMP)
                    ON CONFLICT (jms_melding_id) DO NOTHING
                    """.trimIndent(),
                ).bindMap(mapOf("trekkvedtak" to trekkvedtak, "meldingsId" to meldingsId))
                .executeAndReturnGeneratedKeys("id")
                .mapTo(Long::class.javaObjectType)
                .findOne()
                .orElse(null)
        if (id != null) return id
        checkNotNull(meldingsId) { "Trekkbeviset ble ikke opprettet" }
        return checkNotNull(
            handle
                .createQuery("SELECT id FROM trekkvedtak_historikk WHERE jms_melding_id = :meldingsId")
                .bind("meldingsId", meldingsId)
                .mapTo(Long::class.javaObjectType)
                .findOne()
                .orElse(null),
        ) { "Fant ikke trekkbeviset for meldings-ID: $meldingsId" }
    }

    fun updateTrekkvedtakHistorikkWithTrekkvedtakId(
        trekkbevisId: Long,
        trekkvedtakId: TrekkvedtakId,
        handle: Handle,
    ) {
        val antall =
            handle
                .createUpdate(
                    """
                    UPDATE trekkvedtak_historikk
                    SET trekkvedtak_id = :trekkId,
                        lagring_ok = TRUE,
                        feilmelding = NULL
                    WHERE id = :trekkbevisId
                      AND (trekkvedtak_id IS NULL OR trekkvedtak_id = :trekkId)
                    """.trimIndent(),
                ).bindMap(
                    mapOf(
                        "trekkbevisId" to trekkbevisId,
                        "trekkId" to trekkvedtakId.id,
                    ),
                ).execute()
        check(antall == 1) { "Trekkbeviset $trekkbevisId mangler eller er knyttet til et annet trekkvedtak" }
    }

    fun registrerFeiletLagring(
        trekkbevisId: Long,
        feilmelding: String,
        handle: Handle,
    ) {
        val antall =
            handle
                .createUpdate(
                    """
                    UPDATE trekkvedtak_historikk
                    SET lagring_ok = FALSE,
                        feilmelding = :feilmelding
                    WHERE id = :trekkbevisId
                    """.trimIndent(),
                ).bind("trekkbevisId", trekkbevisId)
                .bind("feilmelding", feilmelding)
                .execute()
        check(antall == 1) { "Trekkbeviset $trekkbevisId mangler" }
    }
}
