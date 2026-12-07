package libs.oppdrag

import libs.oppdrag.intern.Aksjonskode
import libs.oppdrag.intern.DatoMetrikker
import libs.oppdrag.intern.FraXmlFormat
import libs.oppdrag.intern.InnsendteFeltMetrikker
import libs.oppdrag.xml.Oppdrag110
import tools.jackson.databind.JsonNode

sealed interface Oppdrag {
    val metrikker: List<Metrikk>

    data class Utbetaling(
        val oppdragstidslinje: Oppdragstidslinje,
        override val metrikker: List<Metrikk>,
    ) : Oppdrag

    data class Simulering(
        val oppdragstidslinje: Oppdragstidslinje,
        override val metrikker: List<Metrikk>,
    ) : Oppdrag

    data class UgyldigOppdrag(
        val feil: Throwable,
        override val metrikker: List<Metrikk>,
    ) : Oppdrag {
        override fun toString(): String = "UgyldigOppdrag(feil=$feil, cause=${feil.cause}, metrikker=$metrikker)"
    }

    data class UgyldigKombinasjon(
        val feil: Throwable,
        override val metrikker: List<Metrikk>,
    ) : Oppdrag

    data class Metrikk(
        val navn: String,
        val forekomster: List<Forekomst>,
    ) {
        init {
            if (forekomster.isNotEmpty()) {
                val tagKeys = forekomster.first().tags.keys
                require(forekomster.all { it.tags.keys == tagKeys }) {
                    "Alle forekomster av en metrikk må ha samme tag typer!"
                }
            }
        }

        data class Forekomst(
            val tags: Map<String, String>,
        )
    }

    companion object {
        fun fraXml(
            vararg xml: String,
            utgangspunkt: Oppdragstidslinje = Oppdragstidslinje(),
        ) = lagOppdrag(utgangspunkt) {
            FraXmlFormat.oppdrag110FraXml(*xml)
        }

        fun fraJson(
            vararg json: String,
            utgangspunkt: Oppdragstidslinje = Oppdragstidslinje(),
        ) = lagOppdrag(utgangspunkt) {
            FraXmlFormat.oppdrag110FraJson(*json)
        }

        private fun lagOppdrag(
            utgangspunkt: Oppdragstidslinje,
            oppdrag110: () -> Map<JsonNode, Oppdrag110>,
        ): Oppdrag {
            val oppdrag110 =
                runCatching { oppdrag110() }.getOrElse { feil ->
                    return UgyldigOppdrag(feil, emptyList())
                }
            val metrikker = listOfNotNull(InnsendteFeltMetrikker.fra(oppdrag110.keys), DatoMetrikker.fra(oppdrag110.values))

            val aksjonskoder =
                oppdrag110.values
                    .map { it.kodeAksjon }
                    .map(Aksjonskode::fraXml)
                    .toSet()
            if (aksjonskoder.isEmpty()) return UgyldigOppdrag(IllegalArgumentException("Det er ikke sendt inn noen oppdrag!"), metrikker)
            if (aksjonskoder.size != 1) return UgyldigKombinasjon(IllegalArgumentException("Det er sendt inn aksjonskoder på tvers av utbetaling og simulering!"), metrikker)

            val oppdragstidslinje =
                runCatching { FraXmlFormat.fraOppdrag110(oppdrag110.values, utgangspunkt) }.getOrElse { feil ->
                    return UgyldigOppdrag(feil, metrikker)
                }

            return when (aksjonskoder.single()) {
                Aksjonskode.Utbetaling -> Utbetaling(oppdragstidslinje, metrikker + listOfNotNull(DatoMetrikker.fra(oppdrag110.values, oppdragstidslinje)))
                Aksjonskode.Simulering -> Simulering(oppdragstidslinje, metrikker + listOfNotNull(DatoMetrikker.fra(oppdrag110.values, oppdragstidslinje)))
            }
        }
    }
}
