package no.nav.utbetaling.beregning.oppdragsmottak.intern

import java.time.Instant

import libs.oppdrag.Oppdrag

import no.nav.utbetaling.beregning.oppdragsmottak.Oppdragslytter

internal fun interface InternOppdragslytter {
    fun nyttOppdrag(
        innsending: Innsending,
        oppdrag: Oppdrag,
    )
}

internal data class Innsending(
    val xml: String,
    val id: String?,
    val tidspunkt: Instant,
)

internal fun Oppdragslytter.somIntern() = InternOppdragslytter { _, oppdrag -> nyttOppdrag(oppdrag) }
