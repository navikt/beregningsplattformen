package no.nav.utbetaling.beregning.oppdragsmottak

import java.time.Instant

import io.micrometer.core.instrument.MeterRegistry
import libs.log.Log
import libs.oppdrag.Oppdrag
import libs.oppdrag.OppdragId
import libs.oppdrag.Oppdragstidslinje
import org.jdbi.v3.core.Handle

import no.nav.utbetaling.beregning.oppdragsmottak.intern.DatabaseLytter
import no.nav.utbetaling.beregning.oppdragsmottak.intern.LoggeLytter
import no.nav.utbetaling.beregning.oppdragsmottak.intern.MetricsLytter
import no.nav.utbetaling.beregning.oppdragsmottak.intern.OppdragXmlConsumer
import no.nav.utbetaling.beregning.oppdragsmottak.intern.OppdragsmottakRepository
import no.nav.utbetaling.beregning.oppdragsmottak.intern.configFor
import no.nav.utbetaling.beregning.oppdragsmottak.intern.somIntern

class Oppdragsmottak(
    meterRegistry: MeterRegistry,
    config: Map<String, String> = System.getenv(),
    oppdragslyttere: List<Oppdragslytter> = emptyList(),
    private val transaction: (Handle.() -> Unit) -> Unit,
    migrate: (schema: String, location: String) -> Unit,
) {
    private val brukDatabase = config.configFor("OPPDRAGSMOTTAK_DB_ENABLED").toBoolean()

    init {
        if (brukDatabase) {
            Log.info("Kjører migreringer for oppdragsmottak")
            migrate("oppdragsmottak", "classpath:db/migration/oppdragmottak")
            Log.info("Migreringer for oppdragsmottak er fullført")
        }
    }

    private val interneOppdragslyttere =
        listOfNotNull(
            MetricsLytter(meterRegistry),
            LoggeLytter,
            DatabaseLytter(transaction).takeIf { brukDatabase },
        ) + oppdragslyttere.map(Oppdragslytter::somIntern)

    private val oppdragXmlConsumer =
        OppdragXmlConsumer(
            config = config,
            oppdragslyttere = interneOppdragslyttere,
        )

    fun hentOppdragstidslinje(
        oppdragId: Set<OppdragId>,
        beregningstidspunkt: Instant,
    ): Oppdragstidslinje {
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
