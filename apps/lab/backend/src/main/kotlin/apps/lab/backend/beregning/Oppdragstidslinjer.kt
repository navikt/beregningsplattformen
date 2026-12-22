package apps.lab.backend.beregning

import apps.lab.backend.dto.OppdragstidslinjeDTO
import apps.lab.backend.dto.toDTO
import libs.oppdrag.Oppdrag
import libs.oppdrag.Oppdragstidslinje

internal sealed interface Oppdragstidslinjeresultat {
    data class Gyldig(
        val oppdragstidslinjer: Oppdragstidslinjer,
    ) : Oppdragstidslinjeresultat

    data class Ugyldig(
        val feil: Throwable,
        val type: Oppdragsfeil,
        val innsending: Int,
    ) : Oppdragstidslinjeresultat
}

internal enum class Oppdragsfeil {
    UGYLDIG_XML,
    BLANDET_UTBETALING_OG_SIMULERING,
}

internal data class Oppdragstidslinjer private constructor(
    val oppdragstidslinjeDTO: OppdragstidslinjeDTO = OppdragstidslinjeDTO(kjeder = emptyList()),
    val oppdragstidslinje: Oppdragstidslinje = Oppdragstidslinje(),
) {
    companion object {
        fun fra(xml: List<String>): Oppdragstidslinjeresultat =
            Oppdragstidslinjeresultat.Gyldig(
                xml.foldIndexed(Oppdragstidslinjer()) { index, sammenslåttOppdragstidslinjer, xml ->
                    val innsending = index + 1

                    val oppdatertOppdragstidslinje =
                        when (val oppdrag = Oppdrag.fraXml(xml, utgangspunkt = sammenslåttOppdragstidslinjer.oppdragstidslinje)) {
                            is Oppdrag.UgyldigKombinasjon ->
                                return Oppdragstidslinjeresultat.Ugyldig(oppdrag.feil, Oppdragsfeil.BLANDET_UTBETALING_OG_SIMULERING, innsending)
                            is Oppdrag.UgyldigOppdrag ->
                                return Oppdragstidslinjeresultat.Ugyldig(oppdrag.feil, Oppdragsfeil.UGYLDIG_XML, innsending)
                            is Oppdrag.Utbetaling -> oppdrag.oppdragstidslinje
                            is Oppdrag.Simulering -> oppdrag.oppdragstidslinje
                        }

                    Oppdragstidslinjer(
                        oppdragstidslinjeDTO = sammenslåttOppdragstidslinjer.oppdragstidslinjeDTO + oppdatertOppdragstidslinje.toDTO(innsending),
                        oppdragstidslinje = oppdatertOppdragstidslinje,
                    )
                },
            )
    }
}
