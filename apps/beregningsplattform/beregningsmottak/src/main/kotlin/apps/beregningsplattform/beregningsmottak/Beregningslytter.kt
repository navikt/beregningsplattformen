package apps.beregningsplattform.beregningsmottak

import libs.domene.stormaskinberegning.Beregningsdata

interface Beregningslytter {
    fun nyBeregning(beregning: Beregningsdata)
}
