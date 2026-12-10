package no.nav.utbetaling.beregning.oppdragsmottak.intern

import java.time.Instant

import libs.jdbc.Transactions
import libs.oppdrag.Fagområde
import libs.oppdrag.FagsystemId
import libs.oppdrag.OppdragId
import org.intellij.lang.annotations.Language

internal object OppdragsmottakRepository {
    suspend fun lagreBevis(
        innsending: Innsending,
    ): Long =
        @Language("PostgreSQL")
        Transactions
            .currentTransaction()
            .createUpdate(
                "INSERT INTO oppdragsmottak.bevistabell (payload, ekstern_tidspunkt, ekstern_referanse) VALUES (:payload, :ekstern_tidspunkt, :ekstern_referanse) RETURNING id",
            ).bind("payload", innsending.xml)
            .bind("ekstern_tidspunkt", innsending.tidspunkt)
            .bind("ekstern_referanse", innsending.id)
            .executeAndReturnGeneratedKeys()
            .mapTo(Long::class.java)
            .one()

    suspend fun lagreFeil(
        feilmelding: String,
        id: Long,
    ) {
        @Language("PostgreSQL")
        Transactions
            .currentTransaction()
            .createUpdate(
                "INSERT INTO oppdragsmottak.avvist (bevistabell_id, feilmelding) VALUES (:id, :feilmelding)",
            ).bind("id", id)
            .bind("feilmelding", feilmelding)
            .execute()
    }

    suspend fun lagreAkseptert(
        fagomraade: Fagområde,
        fagsystemId: FagsystemId,
        bevistabellId: Long,
    ) {
        @Language("PostgreSQL")
        Transactions
            .currentTransaction()
            .createUpdate(
                "INSERT INTO oppdragsmottak.akseptert (fagsystem_id, fagomraade, bevistabell_id) VALUES (:fagsystem_id, :fagomraade, :bevistabellId)",
            ).bind("fagsystem_id", fagsystemId.id)
            .bind("fagomraade", fagomraade.fagområde)
            .bind("bevistabellId", bevistabellId)
            .execute()
    }

    suspend fun finnOppdrag(
        oppdragId: Set<OppdragId>,
        beregningstidspunkt: Instant,
    ): List<String> {
        val handle = Transactions.currentTransaction()
        if (oppdragId.isEmpty()) return emptyList()

        val parametere = oppdragId.joinToString { "(?, ?)" }

        @Language("PostgreSQL")
        val sql =
            """SELECT payload FROM oppdragsmottak.bevistabell b JOIN oppdragsmottak.akseptert a on b.id = a.bevistabell_id
                |WHERE (a.fagomraade, a.fagsystem_id) IN ($parametere) AND b.ekstern_tidspunkt <= ?
            """.trimMargin()

        return handle
            .createQuery(sql)
            .apply {
                oppdragId.forEachIndexed { index, id ->
                    bind(index * 2, id.fagområde.fagområde)
                    bind(index * 2 + 1, id.fagsystemId.id)
                }
                bind(oppdragId.size * 2, beregningstidspunkt)
            }.mapTo(String::class.java)
            .list()
    }
}
