package apps.beregningsplattform.oppdragsmottak.intern

import libs.log.open
import libs.log.sensitive
import libs.oppdrag.Oppdrag
import libs.oppdrag.UgyldigInnsendingException

internal object UgyldigOppdragLoggeLytter : InternOppdragslytter {
    override fun nyttOppdrag(
        bevis: Bevis,
        oppdrag: Oppdrag,
    ) {
        when (oppdrag) {
            is Oppdrag.Simulering -> sensitive.error("Oppdraget er en simulering.\nXML: {}", bevis.xml)
            is Oppdrag.UgyldigKombinasjon -> sensitive.error("Oppdraget er en ugyldig kombinasjon\nXML: {}", bevis.xml)
            is Oppdrag.UgyldigOppdrag -> {
                open.error("Mottatt ugyldig oppdragg, se team logs for detaljer")
                when (oppdrag.feil) {
                    UgyldigInnsendingException -> sensitive.error("Oppdraget er en simulering. Feilmelding {}\nXML: {}", oppdrag.feil.message, bevis.xml)
                    else -> sensitive.error("Oppdraget er ugyldig.\nXML: {}", bevis.xml, oppdrag.feil)
                }
            }
            is Oppdrag.Utbetaling -> {}
        }
    }
}
