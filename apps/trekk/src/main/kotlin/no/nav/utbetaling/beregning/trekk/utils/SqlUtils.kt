package no.nav.utbetaling.beregning.trekk.utils

import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import javax.sql.DataSource

import kotliquery.Row
import kotliquery.sessionOf
import kotliquery.using

val oppdragTidssone: ZoneId = ZoneId.of("Europe/Oslo")

fun Row.oppdragTidspunkt(kolonne: String): LocalDateTime = underlying.getObject(kolonne, OffsetDateTime::class.java).atZoneSameInstant(oppdragTidssone).toLocalDateTime()

object SqlUtils {
    fun <A> DataSource.transaction(operation: (kotliquery.TransactionalSession) -> A): A =
        using(sessionOf(this, returnGeneratedKey = true, strict = true)) { session ->
            session.transaction(operation)
        }
}

interface IdValueClass {
    val id: Long
}
