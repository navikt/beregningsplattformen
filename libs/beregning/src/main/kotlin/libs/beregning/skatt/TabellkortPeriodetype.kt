package libs.beregning.skatt

import kotlinx.serialization.Serializable

@Serializable
enum class TabellkortPeriodetype {
    VERDIBEREGNET,
    KALENDERBEREGNET,
}
