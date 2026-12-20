package apps.beregningsplattform.skattekortmottak.intern

import java.time.Year

import libs.domene.identifikator.Personidentifikator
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
                INSERT INTO skattekortmottak.bestilling (personident, inntektsaar)
                VALUES (:personident, :inntektsaar)
                ON CONFLICT (personident, inntektsaar) DO NOTHING
                """.trimIndent(),
            ).bind("personident", fnr.identifikator)
            .bind("inntektsaar", year.value)
            .execute()
    }
}
