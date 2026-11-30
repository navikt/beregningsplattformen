package no.nav.utbetaling.beregning.trekk.repository

import kotliquery.TransactionalSession
import kotliquery.queryOf

class TrekkvedtakHistorikkRepository {
    fun insertTrekkvedtak(
        trekkvedtak: String,
        session: TransactionalSession,
        meldingsId: String? = null,
    ) = session.update(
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
}
