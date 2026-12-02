package libs.beregning.aktoer

import kotlinx.serialization.Serializable

import libs.beregning.structural.IdValueClass

@Serializable
@JvmInline
value class AktoerId(
    override val id: Long,
) : IdValueClass
