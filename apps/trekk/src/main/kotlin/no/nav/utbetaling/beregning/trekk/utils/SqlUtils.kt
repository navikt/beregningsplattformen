package no.nav.utbetaling.beregning.trekk.utils

import java.sql.ResultSet
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import javax.sql.DataSource

import org.jdbi.v3.core.Handle

import no.nav.utbetaling.beregning.trekk.TransactionProvider

val oppdragTidssone: ZoneId = ZoneId.of("Europe/Oslo")

fun ResultSet.oppdragTidspunkt(kolonne: String): LocalDateTime = getObject(kolonne, OffsetDateTime::class.java).atZoneSameInstant(oppdragTidssone).toLocalDateTime()

object SqlUtils {
    fun <A> DataSource.transaction(
        readOnly: Boolean,
        operation: (Handle) -> A,
    ): A = TransactionProvider(this).transaction(readOnly = readOnly, operation = operation)
}

interface IdValueClass {
    val id: Long
}
