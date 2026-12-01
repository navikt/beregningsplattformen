package no.nav.utbetaling.beregning.oppdragsmottak.intern

import no.nav.utbetaling.beregning.log.secureLog
import no.nav.utbetaling.beregning.oppdrag.Oppdrag

internal object LoggeLytter : InternOppdragslytter {
    override fun nyttOppdrag(
        xml: String,
        oppdrag: Oppdrag,
    ) {
        // TODO: Det var litt snaut med logging da..
        secureLog.info("Received MQ message: {}", oppdrag.toString())
    }
}
