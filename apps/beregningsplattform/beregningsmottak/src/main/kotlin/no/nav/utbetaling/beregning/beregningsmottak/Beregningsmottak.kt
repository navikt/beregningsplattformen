package no.nav.utbetaling.beregning.beregningsmottak

import javax.sql.DataSource

import libs.jdbc.Transactions
import libs.jdbc.migrate
import libs.log.Log

import no.nav.utbetaling.beregning.beregningsmottak.intern.BeregningConsumer
import no.nav.utbetaling.beregning.beregningsmottak.intern.PersisteringsLytter

class Beregningsmottak(
    config: Map<String, String> = System.getenv(),
    beregningslyttere: List<Beregningslytter>,
    dataSource: DataSource,
    transactions: Transactions,
) {
    init {
        Log.info("Kjører migreringer for beregningsmottak")
        dataSource.migrate(schema = "beregningsmottak") {
            locations("classpath:db/migration/beregningsmottak")
        }
        Log.info("Migreringer for beregningsmottak er fullført")
    }

    private val beregningConsumer = BeregningConsumer(config, beregningslyttere, PersisteringsLytter(transactions))

    fun start() {
        beregningConsumer.start()
    }

    fun stop() {
        beregningConsumer.close()
    }
}
