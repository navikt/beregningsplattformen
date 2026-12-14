package apps.beregningsplattform.oppdragsmottak

import libs.oppdrag.Oppdrag

interface Oppdragslytter {
    fun nyttOppdrag(oppdrag: Oppdrag)
}
