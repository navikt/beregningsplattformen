package no.nav.utbetaling.beregning.oppdragsmottak.intern

import java.time.Instant

import libs.oppdrag.Fagområde
import libs.oppdrag.FagsystemId
import libs.oppdrag.OppdragId
import org.intellij.lang.annotations.Language
import org.jdbi.v3.core.Handle

internal object OppdragsmottakRepository {
    fun lagreBevis(
        handle: Handle,
        innsending: Innsending,
    ): Long =
        @Language("PostgreSQL")
        handle
            .createUpdate(
                "INSERT INTO oppdragsmottak.bevistabell (payload, ekstern_tidspunkt, ekstern_referanse) VALUES (:payload, :ekstern_tidspunkt, :ekstern_referanse) RETURNING id",
            ).bind("payload", innsending.xml)
            .bind("ekstern_tidspunkt", innsending.tidspunkt)
            .bind("ekstern_referanse", innsending.id)
            .executeAndReturnGeneratedKeys()
            .mapTo(Long::class.java)
            .one()

    fun lagreFeil(
        handle: Handle,
        feilmelding: String,
        id: Long,
    ) {
        @Language("PostgreSQL")
        handle
            .createUpdate(
                "INSERT INTO oppdragsmottak.avvist (bevistabell_id, feilmelding) VALUES (:id, :feilmelding)",
            ).bind("id", id)
            .bind("feilmelding", feilmelding)
            .execute()
    }

    fun lagreAkseptert(
        handle: Handle,
        fagomraade: Fagområde,
        fagsystemId: FagsystemId,
        bevistabellId: Long,
    ) {
        @Language("PostgreSQL")
        handle
            .createUpdate(
                "INSERT INTO oppdragsmottak.akseptert (fagsystem_id, fagomraade, bevistabell_id) VALUES (:fagsystem_id, :fagomraade, :bevistabellId)",
            ).bind("fagsystem_id", fagsystemId.id)
            .bind("fagomraade", fagomraade.fagområde)
            .bind("bevistabellId", bevistabellId)
            .execute()
    }

    fun finnOppdrag(
        handle: Handle,
        oppdragId: Set<OppdragId>,
        beregningstidspunkt: Instant,
    ): List<String> {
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
