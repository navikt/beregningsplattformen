package no.nav.utbetaling.beregning.oppdragsmottak.intern

import org.jdbi.v3.core.Handle

import no.nav.utbetaling.beregning.oppdrag.Oppdrag

internal class DatabaseLytter(
    private val transaction: (Handle.() -> Unit) -> Unit,
) : InternOppdragslytter {
    override fun nyttOppdrag(
        xml: String,
        oppdrag: Oppdrag,
    ) {
        transaction {
            val id = OppdragsmottakRepository.lagreBevis(this, xml)
            val oppdrag = Oppdrag.fraXml(xml)

            when (oppdrag) {
                is Oppdrag.Simulering -> OppdragsmottakRepository.lagreFeil(this, "Kan ikke motta simulering via MQ", id)
                is Oppdrag.UgyldigKombinasjon -> OppdragsmottakRepository.lagreFeil(this, " ${oppdrag.feil.message}", id)
                is Oppdrag.UgyldigOppdrag -> OppdragsmottakRepository.lagreFeil(this, " ${oppdrag.feil.message}", id)
                is Oppdrag.Utbetaling -> {
                    val (fagområde, fagsystemId) =
                        oppdrag.oppdragstidslinje.first().second.values.first().let {
                            it.fagområde to it.fagsystemId
                        }
                    OppdragsmottakRepository.lagreAkseptert(this, fagomraade = fagområde, fagsystemId = fagsystemId, bevistabellId = id)
                }
            }
        }
    }
}
