package no.nav.utbetaling.beregning.oppdragsmottak.intern

import libs.oppdrag.Oppdrag
import org.jdbi.v3.core.Handle

internal interface Bevislagrer {
    fun lagreBevis(innsending: Innsending): Long

    fun lagreOppdrag(
        bevisId: Long,
        oppdrag: Oppdrag,
    )
}

internal class DatabaseBevislagrer(
    private val transaction: (Handle.() -> Unit) -> Unit,
) : Bevislagrer {
    override fun lagreBevis(innsending: Innsending): Long {
        var bevisId: Long? = null // TODO: Vi må fikse slik at transaction kan returnere verdier.
        transaction {
            bevisId = OppdragsmottakRepository.lagreBevis(this, innsending)
        }
        return checkNotNull(bevisId)
    }

    override fun lagreOppdrag(
        bevisId: Long,
        oppdrag: Oppdrag,
    ) {
        transaction {
            when (oppdrag) {
                is Oppdrag.Simulering -> OppdragsmottakRepository.lagreFeil(this, "Kan ikke motta simulering via MQ", bevisId)
                is Oppdrag.UgyldigKombinasjon -> OppdragsmottakRepository.lagreFeil(this, "${oppdrag.feil.message}", bevisId)
                is Oppdrag.UgyldigOppdrag -> OppdragsmottakRepository.lagreFeil(this, "${oppdrag.feil.message}", bevisId)
                is Oppdrag.Utbetaling -> {
                    val (fagområde, fagsystemId) =
                        oppdrag.oppdragstidslinje.first().second.values.first().let {
                            it.fagområde to it.fagsystemId
                        }
                    OppdragsmottakRepository.lagreAkseptert(this, fagomraade = fagområde, fagsystemId = fagsystemId, bevistabellId = bevisId)
                }
            }
        }
    }
}

internal object NoopBevislagrer : Bevislagrer {
    override fun lagreBevis(innsending: Innsending): Long = 0L

    override fun lagreOppdrag(
        bevisId: Long,
        oppdrag: Oppdrag,
    ) {
        // noop
    }
}
