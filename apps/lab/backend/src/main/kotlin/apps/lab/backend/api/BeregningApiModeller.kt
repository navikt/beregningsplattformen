package apps.lab.backend.api

import java.time.LocalDate

import kotlinx.serialization.Contextual
import kotlinx.serialization.Serializable

import apps.lab.backend.dto.BeregningstidslinjeDTO
import apps.lab.backend.dto.OppdragstidslinjeDTO
import apps.lab.backend.dto.SkattekortDTO
import apps.lab.backend.dto.TrekkDTO

@Serializable
internal class BeregningRequest(
    @Contextual
    val fom: LocalDate? = null,
    @Contextual
    val tom: LocalDate? = null,
    @Contextual
    val beregningsTidspunkt: LocalDate? = null,
    val xml: List<String>,
    val skattekort: SkattekortDTO? = null,
    val trekk: List<TrekkDTO> = emptyList(),
)

@Serializable
internal data class BeregningResponse(
    val oppdragstidslinje: OppdragstidslinjeDTO,
    val beregningstidslinje: BeregningstidslinjeDTO,
)
