package no.nav.utbetaling.beregning.trekk.repository

import kotliquery.TransactionalSession
import kotliquery.queryOf

import no.nav.utbetaling.beregning.trekk.domain.TrekkvedtakId

class TrekkvedtakHistorikkRepository {
    fun insertTrekkvedtak(
        trekkvedtak: String,
        session: TransactionalSession,
        meldingsId: String? = null,
    ): Long {
        val id =
            session.updateAndReturnGeneratedKey(
                queryOf(
                    """
                    INSERT INTO trekkvedtak_historikk (
                        trekkvedtak,
                        jms_melding_id,
                        tidspkt_reg
                    ) 
                    VALUES (:trekkvedtak, :meldingsId, CURRENT_TIMESTAMP)
                    ON CONFLICT (jms_melding_id) DO NOTHING
                    """.trimIndent(),
                    mapOf("trekkvedtak" to trekkvedtak, "meldingsId" to meldingsId),
                ),
            )
        if (id != null) return id
        checkNotNull(meldingsId) { "Trekkbeviset ble ikke opprettet" }
        return checkNotNull(
            session.single(
                queryOf(
                    "SELECT id FROM trekkvedtak_historikk WHERE jms_melding_id = :meldingsId",
                    mapOf("meldingsId" to meldingsId),
                ),
            ) { it.long("id") },
        ) { "Fant ikke trekkbeviset for meldings-ID: $meldingsId" }
    }

    fun updateTrekkvedtakHistorikkWithTrekkvedtakId(
        trekkbevisId: Long,
        trekkvedtakId: TrekkvedtakId,
        session: TransactionalSession,
    ) {
        val antall =
            session.update(
                queryOf(
                    """
                    UPDATE trekkvedtak_historikk
                    SET trekkvedtak_id = :trekkId
                    WHERE id = :trekkbevisId
                      AND (trekkvedtak_id IS NULL OR trekkvedtak_id = :trekkId)
                    """.trimIndent(),
                    mapOf(
                        "trekkbevisId" to trekkbevisId,
                        "trekkId" to trekkvedtakId.id,
                    ),
                ),
            )
        check(antall == 1) { "Trekkbeviset $trekkbevisId mangler eller er knyttet til et annet trekkvedtak" }
    }
}
