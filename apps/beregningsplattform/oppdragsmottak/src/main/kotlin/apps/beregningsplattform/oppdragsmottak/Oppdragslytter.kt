package apps.beregningsplattform.oppdragsmottak

import libs.beregningcontext.BeregningContext
import libs.domene.identifikator.Gjelder
import libs.oppdrag.OppdragId
import libs.oppdrag.Oppdragstidslinje

interface Oppdragslytter {
    fun nyUtbetalingsinnsending(
        context: BeregningContext,
        gjelder: Gjelder,
        oppdragId: OppdragId,
        oppdragstidslinje: Oppdragstidslinje,
    )
}
