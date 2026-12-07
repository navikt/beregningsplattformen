package libs.oppdrag.intern

import libs.oppdrag.Kidnummer
import libs.tid.Periode
import libs.tid.Tidslinje

internal object Kidnumre {
    internal fun fra(linjer: Linjer): Tidslinje<Kidnummer> {
        return linjer.aktive
            .fold(Tidslinje.Builder<Kidnummer>()) kid@{ builder, (periode, linje) ->
                val kid = linje.kid?.mapVerdi { Kidnummer(it) } ?: return@kid builder
                val fom = linje.datoKidFom ?: periode.fom
                builder.periode(Periode.ÅpenPeriode(fom), kid)
            }.build()
    }
}
