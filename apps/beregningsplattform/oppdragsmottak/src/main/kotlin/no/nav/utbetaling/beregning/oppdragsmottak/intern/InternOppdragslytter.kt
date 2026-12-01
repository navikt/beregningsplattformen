package no.nav.utbetaling.beregning.oppdragsmottak.intern

import no.nav.utbetaling.beregning.oppdrag.Oppdrag
import no.nav.utbetaling.beregning.oppdragsmottak.Oppdragslytter

internal fun interface InternOppdragslytter {
    fun nyttOppdrag(
        xml: String,
        oppdrag: Oppdrag,
    )
}

internal fun Oppdragslytter.somIntern() = InternOppdragslytter { _, oppdrag -> nyttOppdrag(oppdrag) }
