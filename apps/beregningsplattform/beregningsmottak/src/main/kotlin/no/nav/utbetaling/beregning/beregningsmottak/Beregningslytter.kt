package no.nav.utbetaling.beregning.beregningsmottak

import domene.stormaskinberegning.Beregningsdata

interface Beregningslytter {
    fun nyBeregning(beregning: Beregningsdata)
}
