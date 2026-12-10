package no.nav.utbetaling.beregning.beregningsmottak

import domene.stormaskinberegning.Beregningsdata

interface Beregningslytter {
    suspend fun nyBeregning(beregning: Beregningsdata)
}
