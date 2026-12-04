package no.nav.utbetaling.beregning.oppdragsmottak.intern

import libs.log.secureLog
import libs.oppdrag.Oppdrag

internal object LoggeLytter : InternOppdragslytter {
    override fun nyttOppdrag(
        innsending: Innsending,
        oppdrag: Oppdrag,
    ) {
        // TODO: Det var litt snaut med logging da..
        secureLog.info("Received MQ message: {}", oppdrag.toString())
    }
}
