package no.nav.utbetaling.beregning.beregningsmottak.intern

import java.time.Instant

import domene.stormaskinberegning.Beregningsdata
import libs.jdbc.Transactions
import libs.kotlinx.KotlinxJson

object StormaskinberegningRepository {
    suspend fun lagreBevis(
        json: String,
        id: String?,
        tidspunkt: Instant,
    ): Long =
        Transactions
            .currentTransaction()
            .createUpdate(
                """INSERT INTO beregningsmottak.bevistabell (payload, ekstern_referanse, ekstern_tidspunkt) VALUES (:payload, :eksternReferanse, :eksternTidspunkt) RETURNING id""",
            ).bind("payload", json)
            .bind("eksternReferanse", id)
            .bind("eksternTidspunkt", tidspunkt)
            .executeAndReturnGeneratedKeys()
            .mapTo(Long::class.java)
            .one()

    suspend fun lagreBeregning(
        beregninger: List<Beregningsdata>,
        bevisId: Long,
    ) {
        val handle = Transactions.currentTransaction()
        if (beregninger.isEmpty()) return
        handle
            .prepareBatch(
                """INSERT INTO beregningsmottak.stormaskinberegning (id, oppdrag_gjelder, bevistabell_id, beregning)
                |VALUES (:id, :oppdragGjelder, :bevisId, CAST(:beregning AS JSONB))
                """.trimMargin(),
            ).use { batch ->
                beregninger.forEach { beregning ->
                    batch
                        .bind("id", beregning.beregningsId)
                        .bind("oppdragGjelder", beregning.oppdragGjelder)
                        .bind("bevisId", bevisId)
                        .bind("beregning", KotlinxJson.encodeToString(beregning))
                        .add()
                }
                batch.execute()
            }
    }

    suspend fun lagreFeil(
        feilmelding: String,
        bevisId: Long,
    ) {
        Transactions
            .currentTransaction()
            .createUpdate(
                """INSERT INTO beregningsmottak.avvist (feilmelding, bevistabell_id) VALUES (:feilmelding, :bevisId)""",
            ).bind("feilmelding", feilmelding)
            .bind("bevisId", bevisId)
            .execute()
    }
}
