package libs.beregning.aktoer

import kotlinx.serialization.Serializable

@Serializable
@JvmInline
value class AktoerId(
    val id: Long,
)
