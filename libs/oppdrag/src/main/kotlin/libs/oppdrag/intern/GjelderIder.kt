package libs.oppdrag.intern

import libs.domene.identifikator.Personidentifikator
import libs.oppdrag.xml.Oppdrag110
import libs.tid.Periode
import libs.tid.Tidslinje

internal object GjelderIder {
    fun fra(oppdrag110: Oppdrag110): Tidslinje<Personidentifikator> {
        val builder = Tidslinje.Builder<Personidentifikator>()
        val oppdragGjelderId = oppdrag110.oppdragGjelderId

        val gjelderId =
            oppdragGjelderId.personidentifikator()
                ?: error("oppdragGjelderId var ikke en personidentifikator")

        return builder
            .periode(Periode.ÅpenPeriode(oppdrag110.datoOppdragGjelderFom), gjelderId)
            .build()
    }
}
