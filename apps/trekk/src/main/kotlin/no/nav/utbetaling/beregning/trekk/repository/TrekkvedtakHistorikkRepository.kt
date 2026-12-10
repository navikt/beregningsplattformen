package no.nav.utbetaling.beregning.trekk.repository

import org.jdbi.v3.core.Handle

import no.nav.utbetaling.beregning.trekk.domain.TrekkvedtakId

class TrekkvedtakHistorikkRepository {
    fun insertTrekkvedtak(
        trekkvedtak: String,
        session: Handle,
        meldingsId: String? = null,
    ): Long {
        val id =
            session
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
            session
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
        session: Handle,
    ) {
        val antall =
            session
                .createUpdate(
                    """
                    UPDATE trekkvedtak_historikk
                    SET trekkvedtak_id = :trekkId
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
}
