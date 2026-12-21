package apps.beregningsplattform.oppdragsmottak.intern

import libs.beregningcontext.BeregningContext
import libs.log.open
import libs.log.sensitive
import libs.oppdrag.Innsending
import libs.oppdrag.UgyldigInnsendingException

internal object UgyldigOppdragLoggeLytter : InternOppdragslytter {
    override fun nyttOppdrag(
        context: BeregningContext,
        bevis: Bevis,
        innsending: Innsending,
    ) {
        when (innsending) {
            is Innsending.Simulering -> sensitive.error("Oppdraget er en simulering.\nXML: {}", bevis.xml)
            is Innsending.UgyldigInnsending -> {
                open.error("Mottatt ugyldig oppdragg, se team logs for detaljer")
                when (innsending.feil) {
                    UgyldigInnsendingException -> sensitive.error("Oppdraget er en simulering. Feilmelding {}\nXML: {}", innsending.feil.message, bevis.xml)
                    else -> sensitive.error("Oppdraget er ugyldig.\nXML: {}", bevis.xml, innsending.feil)
                }
            }
            is Innsending.Utbetaling -> {}
        }
    }
}
