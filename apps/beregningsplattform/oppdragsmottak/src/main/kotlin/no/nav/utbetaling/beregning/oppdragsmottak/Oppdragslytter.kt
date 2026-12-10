package no.nav.utbetaling.beregning.oppdragsmottak

import libs.oppdrag.Oppdrag

interface Oppdragslytter {
    suspend fun nyttOppdrag(oppdrag: Oppdrag)
}
