package apps.beregningsplattform.beregningsmottak

import javax.sql.DataSource

import apps.beregningsplattform.beregningsmottak.intern.BeregningConsumer
import apps.beregningsplattform.beregningsmottak.intern.PersisteringsLytter
import apps.beregningsplattform.beregningsmottak.intern.TransactionProvider
import libs.jdbc.migrate
import libs.log.open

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
