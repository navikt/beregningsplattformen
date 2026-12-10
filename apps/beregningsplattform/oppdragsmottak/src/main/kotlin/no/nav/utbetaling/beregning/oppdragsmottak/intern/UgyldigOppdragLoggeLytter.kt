package no.nav.utbetaling.beregning.oppdragsmottak.intern

import libs.log.Log
import libs.log.secureLog
import libs.oppdrag.Oppdrag
import libs.oppdrag.UgyldigInnsendingException

internal object UgyldigOppdragLoggeLytter : InternOppdragslytter {
    override fun nyttOppdrag(
        innsending: Innsending,
        oppdrag: Oppdrag,
    ) {
        when (oppdrag) {
            is Oppdrag.Simulering -> secureLog.error("Oppdraget er en simulering.\nXML: {}", innsending.xml)
            is Oppdrag.UgyldigKombinasjon -> secureLog.error("Oppdraget er en ugyldig kombinasjon\nXML: {}", innsending.xml)
            is Oppdrag.UgyldigOppdrag -> {
                Log.error("Motatt ugyldig oppdragg, se team logs for detaljer")
                when (oppdrag.feil) {
                    UgyldigInnsendingException -> secureLog.error("Oppdraget er en simulering. Feilmelding {}\nXML: {}", oppdrag.feil.message, innsending.xml)
                    else -> secureLog.error("Oppdraget er ugyldig.\nXML: {}", innsending.xml, oppdrag.feil)
                }
            }
            is Oppdrag.Utbetaling -> {}
        }
    }
}
