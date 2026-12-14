package apps.trekk.domain

import java.time.LocalDateTime

import apps.trekk.utils.IdValueClass

data class TrekkFagomraade(
    val id: TrekkFagomraadeId? = null,
    val trekkvedtakId: Long,
    val fagomraadeKode: String,
    val tidspktReg: LocalDateTime,
)

@JvmInline
value class TrekkFagomraadeId(
    override val id: Long,
) : IdValueClass
