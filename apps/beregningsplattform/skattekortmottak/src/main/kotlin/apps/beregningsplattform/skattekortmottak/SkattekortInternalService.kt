package apps.beregningsplattform.skattekortmottak

import java.time.Instant
import java.time.LocalDate
import java.time.Year
import java.time.ZoneId

import apps.beregningsplattform.skattekortmottak.intern.SkattekortBestillingRepository
import apps.beregningsplattform.skattekortmottak.intern.SkattekortRepository
import apps.beregningsplattform.skattekortmottak.intern.validerPersonidentOgAar
import libs.domene.identifikator.Personidentifikator
import org.jdbi.v3.core.Handle

private val SKATTEKORT_TIDSSONE: ZoneId = ZoneId.of("Europe/Oslo")

/**
 * Tjeneste ment for bruk av andre deler av beregningsplattform-applikasjonen.
 */
class SkattekortInternalService {
    /** Registrerer manglende bestillinger lokalt i kallers aktive transaksjon, uten HTTP-kall. */
    fun bestillSkattekort(
        tx: Handle,
        fnr: Personidentifikator,
        aar: Year,
    ) {
        check(!tx.isClosed && tx.isInTransaction) {
            "Skattekortbestilling krever et aapent handle med aktiv transaksjon"
        }
        validerPersonidentOgAar(fnr.identifikator, aar.value)
        val dato = LocalDate.ofInstant(Instant.now(), SKATTEKORT_TIDSSONE)
        val innevaerendeAar = Year.of(dato.year)
        if (aar < innevaerendeAar) return

        val kandidataar = linkedSetOf(aar)
        if (aar == innevaerendeAar && dato.isAfter(LocalDate.of(dato.year, 12, 15))) {
            kandidataar.add(aar.plusYears(1))
        }
        kandidataar.forEach { kandidat ->
            if (!SkattekortRepository.finnes(tx, fnr, kandidat)) {
                SkattekortBestillingRepository.registrer(tx, fnr, kandidat)
            }
        }
    }
}
