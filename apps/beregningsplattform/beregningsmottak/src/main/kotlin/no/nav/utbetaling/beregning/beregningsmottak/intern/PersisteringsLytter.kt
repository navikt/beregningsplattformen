package no.nav.utbetaling.beregning.beregningsmottak.intern

import java.time.Instant

import domene.stormaskinberegning.Beregningsdata
import libs.jdbc.Transactions

class PersisteringsLytter(
    private val transactions: Transactions,
) {
    suspend fun nyStormaskinberegningsmelding(
        json: String,
        beregninger: List<Beregningsdata>,
        id: String?,
        tidspunkt: Instant,
    ) {
        transactions.transaction {
            val bevisId = StormaskinberegningRepository.lagreBevis(json, id, tidspunkt)
            StormaskinberegningRepository.lagreBeregning(beregninger, bevisId)
        }
    }

    suspend fun nyStormaskinberegningsmeldingFeil(
        payload: String,
        feilmelding: String,
        jmsMessageID: String,
        tidspunkt: Instant,
    ) {
        transactions.transaction {
            val bevisId = StormaskinberegningRepository.lagreBevis(payload, jmsMessageID, tidspunkt)
            StormaskinberegningRepository.lagreFeil(feilmelding, bevisId)
        }
    }
}
