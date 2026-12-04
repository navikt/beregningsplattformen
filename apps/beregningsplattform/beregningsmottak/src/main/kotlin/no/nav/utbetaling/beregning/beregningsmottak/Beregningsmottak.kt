package no.nav.utbetaling.beregning.beregningsmottak

import javax.sql.DataSource

import libs.jdbc.migrate
import libs.log.Log

import no.nav.utbetaling.beregning.beregningsmottak.intern.BeregningConsumer
import no.nav.utbetaling.beregning.beregningsmottak.intern.PersisteringsLytter
import no.nav.utbetaling.beregning.beregningsmottak.intern.TransactionProvider

class Beregningsmottak(
    config: Map<String, String> = System.getenv(),
    beregningslyttere: List<Beregningslytter>,
    dataSource: DataSource,
) {
    private val brukDatabase = config.configFor("BEREGNINGSMOTTAK_DB_ENABLED").toBoolean()

    private val transactionProvider = TransactionProvider(dataSource)

    init {
        if (brukDatabase) {
            Log.info("Kjører migreringer for beregningsmottak")
            dataSource.migrate(schema = "beregningsmottak") {
                locations("classpath:db/migration/beregningsmottak")
            }
            Log.info("Migreringer for beregningsmottak er fullført")
        }
    }

    private val beregningConsumer = BeregningConsumer(config, beregningslyttere, PersisteringsLytter(transactionProvider::transaction))

    fun start() {
        beregningConsumer.start()
    }

    fun stop() {
        beregningConsumer.close()
    }
}

internal fun Map<String, String>.configFor(key: String): String = requireNotNull(this[key] ?: System.getenv(key)) { "Mangler config for $key" }
