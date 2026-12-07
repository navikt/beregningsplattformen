package libs.beregning.avvent

import java.time.LocalDate
import java.time.LocalDateTime

import libs.beregning.DatoIntervall
import libs.beregning.oppdrag.OppdragId

data class Avvent(
    val id: Long? = null,
    val oppdragId: OppdragId,
    val periode: DatoIntervall,
    val kodeArsak: String,
    val datoOverfores: LocalDate?,
    val kansellert: Boolean = false,
    val bruker: String,
    val tidspktReg: LocalDateTime = LocalDateTime.now(),
)
