package libs.beregningcontext

import org.jdbi.v3.core.Handle

interface BeregningContext {
    val handle: Handle
    val outbox: Outbox

    operator fun invoke(block: BeregningContext.() -> Unit)
}
