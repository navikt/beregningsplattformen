package apps.lab.backend.dto

import java.math.BigDecimal
import java.time.LocalDate

import kotlinx.serialization.Contextual
import kotlinx.serialization.Serializable

@Serializable
internal data class TrekkDTO(
    val trekkType: String,
    val beregningsType: String,
    val skatteReduserende: Boolean,
    @Contextual
    val saldo: BigDecimal? = null,
    @Contextual
    val gyldigTom: LocalDate? = null,
    val trekkPerioder: List<TrekkPeriodeDTO>,
)

@Serializable
internal data class TrekkPeriodeDTO(
    @Contextual
    val sats: BigDecimal,
    val satsType: String,
    @Contextual
    val fom: LocalDate,
    @Contextual
    val tom: LocalDate,
)
