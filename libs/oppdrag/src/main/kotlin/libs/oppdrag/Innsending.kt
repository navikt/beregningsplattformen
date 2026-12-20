package libs.oppdrag

import libs.domene.identifikator.Gjelder
import libs.oppdrag.Oppdrag.Metrikk
import libs.oppdrag.intern.FraXmlFormat
import libs.oppdrag.intern.mapVerdi
import libs.oppdrag.intern.personidentifikator

sealed interface Innsending {
    val metrikker: List<Metrikk>

    data class Utbetaling(
        val gjelder: Gjelder,
        val oppdragId: OppdragId,
        val oppdragstidslinje: Oppdragstidslinje,
        override val metrikker: List<Metrikk>,
    ) : Innsending

    data class Simulering(
        val gjelder: Gjelder,
        val oppdragId: OppdragId,
        val oppdragstidslinje: Oppdragstidslinje,
        override val metrikker: List<Metrikk>,
    ) : Innsending

    data class UgyldigInnsending(
        val feil: Throwable,
        override val metrikker: List<Metrikk>,
    ) : Innsending

    companion object {
        fun fraXml(xml: String): Innsending {
            val jsonOgOppdrag110 =
                runCatching { FraXmlFormat.oppdrag110FraXml(xml) }.getOrElse { feil ->
                    return UgyldigInnsending(feil, emptyList())
                }

            val oppdrag = Oppdrag.lagOppdrag(Oppdragstidslinje()) { jsonOgOppdrag110 }

            val (_, oppdrag110) =
                jsonOgOppdrag110.entries.singleOrNull() ?: return UgyldigInnsending(
                    feil = IllegalArgumentException("Kan bare lese en innsending av gangen, men fikk ${jsonOgOppdrag110.size} stykk."),
                    metrikker = oppdrag.metrikker,
                )

            val gjelder =
                oppdrag110.oppdragGjelderId.personidentifikator() ?: return UgyldigInnsending(
                    feil = IllegalArgumentException("Innsendingen har ugyldig 'oppdragGjelderId': ****"),
                    metrikker = oppdrag.metrikker,
                )

            val oppdragId =
                OppdragId(
                    fagområde =
                        oppdrag110.kodeFagomraade.mapVerdi { Fagområde(it) } ?: return UgyldigInnsending(
                            feil = IllegalArgumentException("Innsendingen har ugyldig 'kodeFagomraade': ${oppdrag110.kodeFagomraade}"),
                            metrikker = oppdrag.metrikker,
                        ),
                    fagsystemId =
                        oppdrag110.fagsystemId.mapVerdi { FagsystemId(it) } ?: return UgyldigInnsending(
                            feil = IllegalArgumentException("Innsendingen har ugyldig 'fagsystemId': ${oppdrag110.fagsystemId}"),
                            metrikker = oppdrag.metrikker,
                        ),
                )

            return when (oppdrag) {
                is Oppdrag.Simulering -> Simulering(gjelder, oppdragId, oppdrag.oppdragstidslinje, oppdrag.metrikker)
                is Oppdrag.UgyldigKombinasjon -> UgyldigInnsending(oppdrag.feil, oppdrag.metrikker)
                is Oppdrag.UgyldigOppdrag -> UgyldigInnsending(oppdrag.feil, oppdrag.metrikker)
                is Oppdrag.Utbetaling -> Utbetaling(gjelder, oppdragId, oppdrag.oppdragstidslinje, oppdrag.metrikker)
            }
        }
    }
}
