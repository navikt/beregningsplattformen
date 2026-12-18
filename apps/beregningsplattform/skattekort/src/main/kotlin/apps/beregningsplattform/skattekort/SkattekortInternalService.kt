package apps.beregningsplattform.skattekort

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.Month
import java.time.Year
import java.time.ZoneId

import apps.beregningsplattform.skattekort.intern.SkattekortBestillingRepository
import apps.beregningsplattform.skattekort.intern.SkattekortRepository
import apps.beregningsplattform.skattekort.intern.validerPersonidentOgAar
import domene.identifikator.Personidentifikator
import domene.skattekort.Skattekort
import org.jdbi.v3.core.Handle

private val SKATTEKORT_TIDSSONE: ZoneId = ZoneId.of("Europe/Oslo")

/**
 * Tjeneste ment for bruk av andre deler av beregningsplattform-applikasjonen.
 */
class SkattekortInternalService {
    /** Henter siste svar for beregningsåret. Et svar uten forskuddstrekk sperrer også for oppslag i fjoråret. */
    fun hentSkattekort(
        handle: Handle,
        fnr: Personidentifikator,
        beregningstidspunkt: LocalDateTime,
    ): Skattekort? {
        val aar = beregningstidspunkt.year
        val aaretsSvar = SkattekortRepository.lesSiste(handle, fnr, aar)
        if (aaretsSvar != null || beregningstidspunkt.month != Month.JANUARY || aar == 1900) return aaretsSvar
        return SkattekortRepository.lesSiste(handle, fnr, aar - 1)
    }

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
