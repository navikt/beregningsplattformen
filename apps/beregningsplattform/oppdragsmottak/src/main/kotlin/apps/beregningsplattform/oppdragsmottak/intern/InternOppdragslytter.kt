package apps.beregningsplattform.oppdragsmottak.intern

import java.time.Instant

import apps.beregningsplattform.oppdragsmottak.Oppdragslytter
import libs.oppdrag.Oppdrag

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
