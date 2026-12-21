package apps.beregningsplattform.oppdragsmottak.intern

import libs.beregningcontext.BeregningContext
import libs.oppdrag.Oppdrag

internal interface Oppdragslagrer {
    fun lagreBevis(bevis: Bevis): Long

    fun lagreOppdrag(
        bevisId: Long,
        oppdrag: Oppdrag,
    )
}

internal class EkteOppdragslagrer(
    val beregningContext: BeregningContext,
) : Oppdragslagrer {
    override fun lagreBevis(bevis: Bevis): Long {
        val handle = beregningContext.handle ?: return 0L
        return OppdragsmottakRepository.lagreBevis(handle, bevis)
    }

    override fun lagreOppdrag(
        bevisId: Long,
        oppdrag: Oppdrag,
    ) {
        val handle = beregningContext.handle ?: return
        when (oppdrag) {
            is Oppdrag.Simulering -> OppdragsmottakRepository.lagreFeil(handle, "Kan ikke motta simulering via MQ", bevisId)
            is Oppdrag.UgyldigKombinasjon -> OppdragsmottakRepository.lagreFeil(handle, "${oppdrag.feil.message}", bevisId)
            is Oppdrag.UgyldigOppdrag -> OppdragsmottakRepository.lagreFeil(handle, "${oppdrag.feil.message}", bevisId)
            is Oppdrag.Utbetaling -> {
                val (fagområde, fagsystemId) =
                    oppdrag.oppdragstidslinje.first().second.values.first().let {
                        it.fagområde to it.fagsystemId
                    }
                OppdragsmottakRepository.lagreAkseptert(
                    handle = handle,
                    fagomraade = fagområde,
                    fagsystemId = fagsystemId,
                    bevistabellId = bevisId,
                )
            }
        }
    }
}

internal object NoopOppdragslagrer : Oppdragslagrer {
    override fun lagreBevis(bevis: Bevis): Long = 0L

    override fun lagreOppdrag(
        bevisId: Long,
        oppdrag: Oppdrag,
    ) {
        // noop
    }
}
