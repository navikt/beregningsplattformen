package libs.beregning.integrasjon

import java.time.LocalDate
import java.time.LocalDateTime

import libs.beregning.DatoIntervall
import libs.beregning.aktoer.AktoerId

data class TestKontekst(
    val gjelder: AktoerId,
    val utbetalesTil: AktoerId?,
    val periode: DatoIntervall,
    val beregnet: LocalDateTime,
    val overfoeringsdato: LocalDate,
    val ledigFrikortBeloep: java.math.BigDecimal? = null,
)
