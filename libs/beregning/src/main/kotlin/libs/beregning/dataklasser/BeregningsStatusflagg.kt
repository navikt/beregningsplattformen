package libs.beregning.dataklasser

import kotlinx.serialization.Serializable

import libs.beregning.Beregning
import libs.beregning.fordeler.BeregningsSegment

@Serializable
enum class BeregningsStatusflagg {
    MANUELL,
    DATOSTYRT,
    MANGLER_SKATTEKORT,
}

fun List<Beregning>.harStatusflagg(status: BeregningsStatusflagg): Boolean = any { it.statusflagg.contains(status) }

fun BeregningsSegment.harStatusflagg(status: BeregningsStatusflagg): Boolean = beregningsStatusflagg.contains(status)
