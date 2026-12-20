package apps.beregningsplattform.beregningsmottak.intern

import java.time.Instant

import libs.domene.stormaskinberegning.Beregningsdata
import libs.kotlinx.KotlinxJson
import org.jdbi.v3.core.Handle

object StormaskinberegningRepository {
    fun lagreBevis(
        handle: Handle,
        json: String,
        id: String?,
        tidspunkt: Instant,
    ): Long =
        handle
            .createUpdate(
                """INSERT INTO beregningsmottak.bevistabell (payload, ekstern_referanse, ekstern_tidspunkt) VALUES (:payload, :eksternReferanse, :eksternTidspunkt) RETURNING id""",
            ).bind("payload", json)
            .bind("eksternReferanse", id)
            .bind("eksternTidspunkt", tidspunkt)
            .executeAndReturnGeneratedKeys()
            .mapTo(Long::class.java)
            .one()

    fun lagreBeregning(
        handle: Handle,
        beregninger: List<Beregningsdata>,
        bevisId: Long,
    ) {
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

    fun lagreFeil(
        handle: Handle,
        feilmelding: String,
        bevisId: Long,
    ) {
        handle
            .createUpdate(
                """INSERT INTO beregningsmottak.avvist (feilmelding, bevistabell_id) VALUES (:feilmelding, :bevisId)""",
            ).bind("feilmelding", feilmelding)
            .bind("bevisId", bevisId)
            .execute()
    }
}
