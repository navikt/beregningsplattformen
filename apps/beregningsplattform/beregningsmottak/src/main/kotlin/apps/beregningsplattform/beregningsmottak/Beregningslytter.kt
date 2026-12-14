package apps.beregningsplattform.beregningsmottak

import domene.stormaskinberegning.Beregningsdata

interface Beregningslytter {
    fun nyBeregning(beregning: Beregningsdata)
}
