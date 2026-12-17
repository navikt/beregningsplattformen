package apps.trekk.repository

import apps.trekk.domain.TrekkvedtakId
import org.jdbi.v3.core.Handle

class TrekkvedtakHistorikkRepository {
    fun insertTrekkvedtak(
        trekkvedtak: String,
        handle: Handle,
        meldingsId: String? = null,
    ): Long =
        insertNyttTrekkvedtak(trekkvedtak, handle, meldingsId)
            ?: finnIdForMelding(checkNotNull(meldingsId), handle)

    fun insertNyttTrekkvedtak(
        trekkvedtak: String,
        handle: Handle,
        meldingsId: String?,
    ): Long? =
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

    private fun finnIdForMelding(
        meldingsId: String,
        handle: Handle,
    ): Long =
        checkNotNull(
            handle
                .createQuery("SELECT id FROM trekkvedtak_historikk WHERE jms_melding_id = :meldingsId")
                .bind("meldingsId", meldingsId)
                .mapTo(Long::class.javaObjectType)
                .findOne()
                .orElse(null),
        ) { "Fant ikke trekkbeviset for meldings-ID: $meldingsId" }

    fun hentTrekkvedtak(
        id: Long,
        handle: Handle,
    ): String? =
        handle
            .createQuery("SELECT trekkvedtak FROM trekkvedtak_historikk WHERE id = :id")
            .bind("id", id)
            .mapTo(String::class.java)
            .findOne()
            .orElse(null)

    fun laasOgHentKobletVedtak(
        id: Long,
        handle: Handle,
    ): TrekkvedtakId? =
        handle
            .createQuery("SELECT trekkvedtak_id FROM trekkvedtak_historikk WHERE id = :id FOR UPDATE")
            .bind("id", id)
            .map { rad, _ -> LaastTrekkbevis(rad.getObject("trekkvedtak_id", Long::class.javaObjectType)?.let(::TrekkvedtakId)) }
            .findOne()
            .orElseThrow { IllegalStateException("Fant ikke trekkbeviset") }
            .trekkvedtakId

    private data class LaastTrekkbevis(
        val trekkvedtakId: TrekkvedtakId?,
    )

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
