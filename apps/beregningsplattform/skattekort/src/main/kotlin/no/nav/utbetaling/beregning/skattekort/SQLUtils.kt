package no.nav.utbetaling.beregning.skattekort

import javax.sql.DataSource

import kotliquery.TransactionalSession
import kotliquery.sessionOf
import kotliquery.using

fun <A> DataSource.transaction(operation: (TransactionalSession) -> A): A =
    using(sessionOf(this, returnGeneratedKey = true)) { session ->
        session.transaction { tx ->
            operation(tx)
        }
    }
