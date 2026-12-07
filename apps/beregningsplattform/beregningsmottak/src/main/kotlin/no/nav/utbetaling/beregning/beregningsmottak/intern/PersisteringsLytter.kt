package no.nav.utbetaling.beregning.beregningsmottak.intern

import java.time.Instant

import domene.stormaskinberegning.Beregningsdata
import org.jdbi.v3.core.Handle

class PersisteringsLytter(
    private val transaction: (Handle.() -> Unit) -> Unit,
) {
    fun nyStormaskinberegningsmelding(
        json: String,
        beregninger: List<Beregningsdata>,
        id: String?,
        tidspunkt: Instant,
    ) {
        transaction {
            val bevisId = StormaskinberegningRepository.lagreBevis(this, json, id, tidspunkt)
            StormaskinberegningRepository.lagreBeregning(this, beregninger, bevisId)
        }
    }

    fun nyStormaskinberegningsmeldingFeil(
        payload: String,
        feilmelding: String,
        jmsMessageID: String,
        tidspunkt: Instant,
    ) {
        transaction {
            val bevisId = StormaskinberegningRepository.lagreBevis(this, payload, jmsMessageID, tidspunkt)
            StormaskinberegningRepository.lagreFeil(this, feilmelding, bevisId)
        }
    }
}
