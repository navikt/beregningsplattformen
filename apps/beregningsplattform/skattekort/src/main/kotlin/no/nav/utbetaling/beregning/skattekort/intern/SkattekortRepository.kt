package no.nav.utbetaling.beregning.skattekort.intern

import org.jdbi.v3.core.Handle

// TODO: Ikke ferdig implementert. Må utvides med forskuddstrekk og tilleggsopplysninger.
internal object SkattekortRepository {
    fun lagre(
        handle: Handle,
        personident: String,
        inntektsaar: Int,
        kilde: String,
    ): Long =
        handle
            .createUpdate(
                "INSERT INTO skattekort.skattekort (personident, inntektsaar, kilde) VALUES (:personident, :inntektsaar, :kilde) RETURNING id",
            ).bind("personident", personident)
            .bind("inntektsaar", inntektsaar)
            .bind("kilde", kilde)
            .executeAndReturnGeneratedKeys()
            .mapTo(Long::class.java)
            .one()
}
