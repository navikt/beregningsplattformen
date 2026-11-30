package no.nav.utbetaling.beregning.oppdragsmottak

import no.nav.utbetaling.beregning.oppdrag.Oppdrag

interface Oppdragslytter {
    fun nyttOppdrag(oppdrag: Oppdrag)
}
