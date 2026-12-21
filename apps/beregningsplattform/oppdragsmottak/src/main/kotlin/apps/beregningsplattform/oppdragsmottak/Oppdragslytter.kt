package apps.beregningsplattform.oppdragsmottak

import libs.oppdrag.Innsending

interface Oppdragslytter {
    fun nyttOppdrag(innsending: Innsending)
}
