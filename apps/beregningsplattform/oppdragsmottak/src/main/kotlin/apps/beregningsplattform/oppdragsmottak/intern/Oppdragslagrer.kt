package apps.beregningsplattform.oppdragsmottak.intern

import libs.beregningcontext.BeregningContext
import libs.oppdrag.Innsending

internal interface Oppdragslagrer {
    fun lagreBevis(bevis: Bevis): Long

    fun lagreOppdrag(
        bevisId: Long,
        innsending: Innsending,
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
        innsending: Innsending,
    ) {
        val handle = beregningContext.handle ?: return
        when (innsending) {
            is Innsending.Simulering -> OppdragsmottakRepository.lagreFeil(handle, "Kan ikke motta simulering via MQ", bevisId)
            is Innsending.UgyldigInnsending -> OppdragsmottakRepository.lagreFeil(handle, "${innsending.feil.message}", bevisId)
            is Innsending.Utbetaling -> {
                OppdragsmottakRepository.lagreAkseptert(
                    handle = handle,
                    fagomraade = innsending.oppdragId.fagområde,
                    fagsystemId = innsending.oppdragId.fagsystemId,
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
        innsending: Innsending,
    ) {
        // noop
    }
}
