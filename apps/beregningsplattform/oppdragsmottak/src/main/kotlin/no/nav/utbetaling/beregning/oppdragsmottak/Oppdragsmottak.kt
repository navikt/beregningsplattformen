package no.nav.utbetaling.beregning.oppdragsmottak

import java.time.Instant

import io.micrometer.core.instrument.MeterRegistry
import libs.log.open
import libs.oppdrag.Oppdrag
import libs.oppdrag.OppdragId
import libs.oppdrag.Oppdragstidslinje
import org.jdbi.v3.core.Handle

import no.nav.utbetaling.beregning.oppdragsmottak.intern.DatabaseBevislagrer
import no.nav.utbetaling.beregning.oppdragsmottak.intern.MetricsLytter
import no.nav.utbetaling.beregning.oppdragsmottak.intern.NoopBevislagrer
import no.nav.utbetaling.beregning.oppdragsmottak.intern.OppdragXmlConsumer
import no.nav.utbetaling.beregning.oppdragsmottak.intern.OppdragsmottakRepository
import no.nav.utbetaling.beregning.oppdragsmottak.intern.UgyldigOppdragLoggeLytter
import no.nav.utbetaling.beregning.oppdragsmottak.intern.somIntern

class Oppdragsmottak(
    meterRegistry: MeterRegistry,
    config: Map<String, String> = System.getenv(),
    oppdragslyttere: List<Oppdragslytter> = emptyList(),
    private val transaction: ((Handle.() -> Unit) -> Unit)?,
    migrate: ((schema: String, location: String) -> Unit)?,
) {
    init {
        migrate?.let {
            open.info("Kjører migreringer for oppdragsmottak")
            it("oppdragsmottak", "classpath:db/migration/oppdragmottak")
            open.info("Migreringer for oppdragsmottak er fullført")
        }
    }

    private val interneOppdragslyttere =
        listOfNotNull(
            MetricsLytter(meterRegistry),
            UgyldigOppdragLoggeLytter,
        ) + oppdragslyttere.map(Oppdragslytter::somIntern)

    private val oppdragXmlConsumer =
        OppdragXmlConsumer(
            config = config,
            bevislagrer = transaction?.let(::DatabaseBevislagrer) ?: NoopBevislagrer,
            oppdragslyttere = interneOppdragslyttere,
        )

    fun hentOppdragstidslinje(
        oppdragId: Set<OppdragId>,
        beregningstidspunkt: Instant,
    ): Oppdragstidslinje {
        val transaction = transaction ?: return Oppdragstidslinje()
        val payloads = mutableListOf<String>()
        transaction {
            payloads.addAll(OppdragsmottakRepository.finnOppdrag(this, oppdragId, beregningstidspunkt))
        }
        val oppdrag = Oppdrag.fraXml(*payloads.toTypedArray())
        return when (oppdrag) {
            is Oppdrag.Simulering -> throw IllegalStateException("Simulering ikke akseptert her")
            is Oppdrag.UgyldigKombinasjon -> throw IllegalStateException("Feil i oppdrag ${oppdrag.feil.message}")
            is Oppdrag.UgyldigOppdrag -> throw IllegalStateException("Ugyldig oppdrag ${oppdrag.feil.message}")
            is Oppdrag.Utbetaling -> oppdrag.oppdragstidslinje
        }
    }

    fun start() {
        oppdragXmlConsumer.start()
    }

    fun stop() {
        oppdragXmlConsumer.close()
    }
}
