package apps.beregningsplattform.oppdragsmottak.intern

import java.time.Instant

import apps.beregningsplattform.oppdragsmottak.Oppdragslytter
import libs.oppdrag.Innsending

internal fun interface InternOppdragslytter {
    fun nyttOppdrag(
        bevis: Bevis,
        innsending: Innsending,
    )
}

internal data class Bevis(
    val xml: String,
    val id: String?,
    val tidspunkt: Instant,
)

internal fun Oppdragslytter.somIntern() = InternOppdragslytter { _, oppdrag -> nyttOppdrag(oppdrag) }
