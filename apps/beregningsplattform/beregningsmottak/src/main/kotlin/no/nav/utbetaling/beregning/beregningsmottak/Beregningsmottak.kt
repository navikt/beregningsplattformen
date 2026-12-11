package no.nav.utbetaling.beregning.beregningsmottak

import javax.sql.DataSource

import libs.jdbc.migrate
import libs.log.open

import no.nav.utbetaling.beregning.beregningsmottak.intern.BeregningConsumer
import no.nav.utbetaling.beregning.beregningsmottak.intern.PersisteringsLytter
import no.nav.utbetaling.beregning.beregningsmottak.intern.TransactionProvider

class Beregningsmottak(
    config: Map<String, String> = System.getenv(),
    beregningslyttere: List<Beregningslytter>,
    dataSource: DataSource,
) {
    private val transactionProvider = TransactionProvider(dataSource)

    init {
        open.info("Kjører migreringer for beregningsmottak")
        dataSource.migrate(schema = "beregningsmottak") {
            locations("classpath:db/migration/beregningsmottak")
        }
        open.info("Migreringer for beregningsmottak er fullført")
    }

    private val beregningConsumer = BeregningConsumer(config, beregningslyttere, PersisteringsLytter(transactionProvider::transaction))

    fun start() {
        beregningConsumer.start()
    }

    fun stop() {
        beregningConsumer.close()
    }
}
