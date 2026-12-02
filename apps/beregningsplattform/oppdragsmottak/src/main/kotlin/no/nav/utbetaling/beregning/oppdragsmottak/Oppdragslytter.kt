package no.nav.utbetaling.beregning.oppdragsmottak

import libs.oppdrag.Oppdrag

interface Oppdragslytter {
    fun nyttOppdrag(oppdrag: Oppdrag)
}
