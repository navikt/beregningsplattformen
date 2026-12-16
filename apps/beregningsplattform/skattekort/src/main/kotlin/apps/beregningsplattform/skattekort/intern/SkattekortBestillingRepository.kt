package apps.beregningsplattform.skattekort.intern

import java.time.Year
import java.util.UUID

import domene.identifikator.Personidentifikator
import org.jdbi.v3.core.Handle

internal object SkattekortBestillingRepository {
    fun registrer(
        handle: Handle,
        fnr: Personidentifikator,
        year: Year,
    ) {
        validerPersonidentOgAar(fnr.identifikator, year.value)
        handle
            .createUpdate(
                """
                INSERT INTO skattekort.bestilling (personident, inntektsaar)
                VALUES (:personident, :inntektsaar)
                ON CONFLICT (personident, inntektsaar) DO NOTHING
                """.trimIndent(),
            ).bind("personident", fnr.identifikator)
            .bind("inntektsaar", year.value)
            .execute()
    }

    fun plukk(tx: Handle): PlukketSkattekortbestilling? =
        tx
            .createQuery(
                """
                WITH kandidat AS (
                    SELECT id
                    FROM skattekort.bestilling
                    WHERE sendt_tidspunkt IS NULL
                        AND neste_forsoek <= statement_timestamp()
                        AND (lease_utloeper IS NULL OR lease_utloeper <= statement_timestamp())
                    ORDER BY neste_forsoek, id
                    LIMIT 1
                    FOR UPDATE SKIP LOCKED
                )
                UPDATE skattekort.bestilling b
                SET lease_token = gen_random_uuid(),
                    lease_utloeper = clock_timestamp() + INTERVAL '60 seconds'
                FROM kandidat
                WHERE b.id = kandidat.id
                RETURNING b.id, b.personident, b.inntektsaar, b.lease_token
                """.trimIndent(),
            ).map { rs, _ ->
                PlukketSkattekortbestilling(
                    id = rs.getLong("id"),
                    personident = rs.getString("personident"),
                    inntektsaar = rs.getInt("inntektsaar"),
                    leaseToken = rs.getObject("lease_token", UUID::class.java),
                )
            }.findOne()
            .orElse(null)

    fun markerSendt(
        tx: Handle,
        bestilling: PlukketSkattekortbestilling,
    ): Boolean =
        tx
            .createUpdate(
                """
                UPDATE skattekort.bestilling
                SET sendt_tidspunkt = statement_timestamp(),
                    lease_token = NULL,
                    lease_utloeper = NULL
                WHERE id = :id AND lease_token = :leaseToken AND sendt_tidspunkt IS NULL
                """.trimIndent(),
            ).bind("id", bestilling.id)
            .bind("leaseToken", bestilling.leaseToken)
            .execute() == 1

    fun utsett(
        tx: Handle,
        bestilling: PlukketSkattekortbestilling,
    ): Boolean =
        tx
            .createUpdate(
                """
                UPDATE skattekort.bestilling
                SET antall_forsoek = antall_forsoek + 1,
                    neste_forsoek = statement_timestamp()
                        + LEAST(900, 30 * (1 << LEAST(antall_forsoek, 5))) * INTERVAL '1 second',
                    lease_token = NULL,
                    lease_utloeper = NULL
                WHERE id = :id AND lease_token = :leaseToken AND sendt_tidspunkt IS NULL
                """.trimIndent(),
            ).bind("id", bestilling.id)
            .bind("leaseToken", bestilling.leaseToken)
            .execute() == 1

    fun koestatus(tx: Handle): SkattekortKoestatus =
        tx
            .createQuery(
                """
                SELECT count(*) AS antall,
                    coalesce(extract(epoch FROM statement_timestamp() - min(tidspkt_reg)), 0) AS eldste_sekunder
                FROM skattekort.bestilling
                WHERE sendt_tidspunkt IS NULL
                """.trimIndent(),
            ).map { rs, _ ->
                SkattekortKoestatus(
                    antall = rs.getLong("antall"),
                    eldsteSekunder = rs.getDouble("eldste_sekunder"),
                )
            }.one()
}

internal data class PlukketSkattekortbestilling(
    val id: Long,
    val personident: String,
    val inntektsaar: Int,
    val leaseToken: UUID,
)

internal data class SkattekortKoestatus(
    val antall: Long,
    val eldsteSekunder: Double,
)
