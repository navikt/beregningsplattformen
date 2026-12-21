package apps.beregningsplattform.beregningsmottak

import javax.sql.DataSource

import apps.beregningsplattform.beregningsmottak.intern.BeregningConsumer
import apps.beregningsplattform.beregningsmottak.intern.PersisteringsLytter
import apps.beregningsplattform.beregningsmottak.intern.TransactionProvider
import libs.log.open

class Beregningsmottak(
    config: Map<String, String> = System.getenv(),
    beregningslyttere: List<Beregningslytter>,
    dataSource: DataSource,
    migrate: ((schema: String, location: String) -> Unit)?,
) {
    private val transactionProvider = TransactionProvider(dataSource)

    init {
        migrate?.let {
            open.info("Kjører migreringer for beregningsmottak")
            it("beregningsmottak", "classpath:db/migration/beregningsmottak")
            open.info("Migreringer for beregningsmottak er fullført")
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
