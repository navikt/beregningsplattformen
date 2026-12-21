package apps.beregningsplattform.oppdragsmottak.intern

import java.time.Instant

import apps.beregningsplattform.oppdragsmottak.Oppdragslytter
import libs.beregningcontext.BeregningContext
import libs.oppdrag.Innsending

internal fun interface InternOppdragslytter {
    fun nyttOppdrag(
        context: BeregningContext,
        bevis: Bevis,
        innsending: Innsending,
    )
}

internal data class Bevis(
    val xml: String,
    val id: String?,
    val tidspunkt: Instant,
)

internal fun Oppdragslytter.somIntern() =
    InternOppdragslytter { context, _, innsending ->
        val utbetaling = (innsending as? Innsending.Utbetaling) ?: return@InternOppdragslytter
        nyUtbetalingsinnsending(
            context = context,
            gjelder = utbetaling.gjelder,
            oppdragId = utbetaling.oppdragId,
            oppdragstidslinje = utbetaling.oppdragstidslinje,
        )
    }
