package no.nav.utbetaling.beregning.oppdragsmottak

import java.time.LocalDateTime
import javax.sql.DataSource

import io.micrometer.core.instrument.MeterRegistry
import org.jdbi.v3.core.Jdbi

import no.nav.utbetaling.beregning.jdbc.migrate
import no.nav.utbetaling.beregning.log.Log
import no.nav.utbetaling.beregning.oppdrag.Fagområde
import no.nav.utbetaling.beregning.oppdrag.FagsystemId
import no.nav.utbetaling.beregning.oppdrag.Oppdrag
import no.nav.utbetaling.beregning.oppdrag.Oppdragstidslinje
import no.nav.utbetaling.beregning.oppdragsmottak.intern.MetricsLytter
import no.nav.utbetaling.beregning.oppdragsmottak.intern.OppdragsmottakRepository

class Oppdragsmottak(
    meterRegistry: MeterRegistry,
    config: Map<String, String> = System.getenv(),
    oppdragslyttere: List<Oppdragslytter> = emptyList(),
    dataSource: DataSource,
    brukDatabase: Boolean,
) {
    init {
        if (brukDatabase) {
            Log.info("Kjører migreringer for oppdragsmottak")
            dataSource.migrate(schema = "oppdragsmottak") {
                locations("classpath:db/migration/oppdragmottak")
            }
            Log.info("Migreringer for oppdragsmottak er fullført")
        }
    }

    private val jdbi = Jdbi.create(dataSource)

    private val oppdragXmlConsumer =
        OppdragXmlConsumer(
            config = config,
            oppdragslyttere = listOf(MetricsLytter(meterRegistry)) + oppdragslyttere,
            jdbi = jdbi,
            brukDatabase = brukDatabase,
        )

    fun hentOppdragstidslinje(
        fagområde: Fagområde,
        fagsystemId: FagsystemId,
        beregningstidspunkt: LocalDateTime,
    ): Oppdragstidslinje =
        jdbi.inTransaction<Oppdragstidslinje, Exception> { handle ->
            val payloads = OppdragsmottakRepository.finnOppdrag(handle, fagområde, fagsystemId, beregningstidspunkt).toTypedArray()
            val oppdrag = Oppdrag.fraXml(*payloads)
            when (oppdrag) {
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
