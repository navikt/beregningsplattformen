package no.nav.utbetaling.beregning.oppdragsmottak

import java.time.LocalDateTime
import javax.sql.DataSource

import io.micrometer.core.instrument.MeterRegistry

import no.nav.utbetaling.beregning.jdbc.migrate
import no.nav.utbetaling.beregning.log.Log
import no.nav.utbetaling.beregning.oppdrag.Fagområde
import no.nav.utbetaling.beregning.oppdrag.FagsystemId
import no.nav.utbetaling.beregning.oppdrag.Oppdrag
import no.nav.utbetaling.beregning.oppdrag.Oppdragstidslinje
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
    dataSource: DataSource,
) {
    private val brukDatabase = config.configFor("OPPDRAGSMOTTAK_DB_ENABLED").toBoolean()

    init {
        if (brukDatabase) {
            Log.info("Kjører migreringer for oppdragsmottak")
            dataSource.migrate(schema = "oppdragsmottak") {
                locations("classpath:db/migration/oppdragmottak")
            }
            Log.info("Migreringer for oppdragsmottak er fullført")
        }
    }

    private val transactionProvider = TransactionProvider(dataSource)

    private val interneOppdragslyttere =
        listOfNotNull(
            MetricsLytter(meterRegistry),
            LoggeLytter,
            DatabaseLytter(transactionProvider::transaction).takeIf { brukDatabase },
        ) + oppdragslyttere.map(Oppdragslytter::somIntern)

    private val oppdragXmlConsumer =
        OppdragXmlConsumer(
            config = config,
            oppdragslyttere = interneOppdragslyttere,
        )

    fun hentOppdragstidslinje(
        fagområde: Fagområde,
        fagsystemId: FagsystemId,
        beregningstidspunkt: LocalDateTime,
    ): Oppdragstidslinje =
        transactionProvider.transaction {
            val payloads = OppdragsmottakRepository.finnOppdrag(this, fagområde, fagsystemId, beregningstidspunkt).toTypedArray()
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
