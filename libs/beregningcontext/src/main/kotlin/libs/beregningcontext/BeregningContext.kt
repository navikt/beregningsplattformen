package libs.beregningcontext

import org.jdbi.v3.core.Handle

interface BeregningContext {
    val outbox: Outbox

    // TODO: Er null bare fordi vi ikke har DB i prod ennå..
    val handle: Handle?

    operator fun <R> invoke(block: BeregningContext.() -> R): R
}
