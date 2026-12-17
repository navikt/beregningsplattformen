package no.nav.beregning.jobb.mdc

import no.nav.beregning.jobb.Jobbinput

/** Ekstra loggkontekst (MDC) en konsument vil legge på mens en jobb kjøres. Motor: LogInformasjon. */
class LogInformasjon(
    val felterMedVerdi: Map<String, String>,
)

/**
 * Lar konsumenten berike logger med egen kontekst (f.eks. en forretningsnøkkel) mens en jobb kjører.
 * Motor: JobbLogginfoProvider. Returner null for ingen ekstra felter.
 *
 * Merk: legg aldri personopplysninger eller payload i MDC. Verdiene havner i alle logglinjer.
 */
fun interface JobbLogginfoProvider {
    fun hentInformasjon(input: Jobbinput): LogInformasjon?
}

/** Standard: ingen ekstra loggkontekst. Motor: NoExtraLogInfoProvider. */
object NoExtraLogInfoProvider : JobbLogginfoProvider {
    override fun hentInformasjon(input: Jobbinput): LogInformasjon? = null
}
