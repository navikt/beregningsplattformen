package no.nav.utbetaling.beregning.oppdragsmottak.intern

import java.time.LocalDateTime

import org.intellij.lang.annotations.Language
import org.jdbi.v3.core.Handle

import no.nav.utbetaling.beregning.oppdrag.Fagområde
import no.nav.utbetaling.beregning.oppdrag.FagsystemId

object OppdragsmottakRepository {
    fun lagreBevis(
        handle: Handle,
        payload: String,
    ): Long =
        @Language("PostgreSQL")
        handle
            .createUpdate(
                "INSERT INTO oppdragsmottak.bevistabell (payload) VALUES (:payload) RETURNING id",
            ).bind("payload", payload)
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
        fagområde: Fagområde,
        fagsystemId: FagsystemId,
        beregningstidspunkt: LocalDateTime,
    ): List<String> =
        @Language("PostgreSQL")
        handle
            .createQuery(
                """SELECT payload FROM oppdragsmottak.bevistabell b JOIN oppdragsmottak.akseptert a on b.id = a.bevistabell_id
                |WHERE a.fagomraade = :fagomraade AND a.fagsystem_id = :fagsystem_id AND b.tidspkt_reg <= :beregningstidspunkt
                """.trimMargin(),
            ).bind("fagomraade", fagområde.fagområde)
            .bind("fagsystem_id", fagsystemId.id)
            .bind("beregningstidspunkt", beregningstidspunkt)
            .mapTo(String::class.java)
            .list()
}
