package no.nav.utbetaling.beregning.oppdragsmottak

import java.time.Instant

import io.micrometer.core.instrument.MeterRegistry
import libs.jdbc.Transactions
import libs.log.Log
import libs.oppdrag.Oppdrag
import libs.oppdrag.OppdragId
import libs.oppdrag.Oppdragstidslinje

import no.nav.utbetaling.beregning.oppdragsmottak.intern.DatabaseLytter
import no.nav.utbetaling.beregning.oppdragsmottak.intern.MetricsLytter
import no.nav.utbetaling.beregning.oppdragsmottak.intern.OppdragXmlConsumer
import no.nav.utbetaling.beregning.oppdragsmottak.intern.OppdragsmottakRepository
import no.nav.utbetaling.beregning.oppdragsmottak.intern.somIntern

class Oppdragsmottak(
    meterRegistry: MeterRegistry,
    config: Map<String, String> = System.getenv(),
    oppdragslyttere: List<Oppdragslytter> = emptyList(),
    private val transactions: Transactions?,
    migrate: ((schema: String, location: String) -> Unit)?,
) {
    init {
        migrate?.let {
            Log.info("Kjører migreringer for oppdragsmottak")
            it("oppdragsmottak", "classpath:db/migration/oppdragmottak")
            Log.info("Migreringer for oppdragsmottak er fullført")
        }
    }

    private val interneOppdragslyttere =
        listOfNotNull(
            MetricsLytter(meterRegistry),
            transactions?.let(::DatabaseLytter),
        ) + oppdragslyttere.map(Oppdragslytter::somIntern)

    private val oppdragXmlConsumer =
        OppdragXmlConsumer(
            config = config,
            oppdragslyttere = interneOppdragslyttere,
        )

    suspend fun hentOppdragstidslinje(
        oppdragId: Set<OppdragId>,
        beregningstidspunkt: Instant,
    ): Oppdragstidslinje {
        val transactions = transactions ?: return Oppdragstidslinje()
        val payloads =
            transactions.transaction {
                OppdragsmottakRepository.finnOppdrag(oppdragId, beregningstidspunkt)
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
