package no.nav.utbetaling.beregning.oppdragsmottak

import java.time.LocalDateTime

import io.micrometer.core.instrument.MeterRegistry

import no.nav.utbetaling.beregning.oppdrag.Fagområde
import no.nav.utbetaling.beregning.oppdrag.FagsystemId
import no.nav.utbetaling.beregning.oppdrag.Oppdragstidslinje
import no.nav.utbetaling.beregning.oppdragsmottak.intern.MetricsLytter
import no.nav.utbetaling.beregning.oppdragsmottak.intern.OppdragXmlConsumer

class Oppdragsmottak(
    meterRegistry: MeterRegistry,
    config: Map<String, String>,
    oppdragslyttere: List<Oppdragslytter> = emptyList(),
) {
    private val oppdragXmlConsumer =
        OppdragXmlConsumer(
            config = config,
            oppdragslyttere = listOf(MetricsLytter(meterRegistry)) + oppdragslyttere,
        )

    fun hentOppdragstidslinje(
        fagområde: Fagområde,
        fagsystemId: FagsystemId,
        beregningstidspunkt: LocalDateTime,
    ): Oppdragstidslinje {
        return Oppdragstidslinje() // TODO hente fra database
    }

    fun start() {
        oppdragXmlConsumer.start()
    }

    fun stop() {
        oppdragXmlConsumer.close()
    }
}
