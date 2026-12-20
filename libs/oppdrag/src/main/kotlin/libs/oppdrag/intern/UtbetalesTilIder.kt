package libs.oppdrag.intern

import libs.domene.identifikator.UtbetalesTil
import libs.tid.Periode
import libs.tid.Tidslinje

internal object UtbetalesTilIder {
    fun fra(linjer: Linjer): Tidslinje<UtbetalesTil> {
        val builder = Tidslinje.Builder<UtbetalesTil>()

        linjer.aktive.forEach linje@{ (_, linje) ->
            val utbetalesTilId = linje.utbetalesTilId ?: return@linje
            val utbetalesTilFom = linje.datoUtbetalesTilIdFom ?: linje.datoVedtakFom

            val utbetalesTil =
                utbetalesTilId.personidentifikator()
                    ?: utbetalesTilId.organisasjonsnummer()
                    ?: error("utbetalesTilId på linje ${linje.delytelseId} er verken personidentifikator eller organisasjonsnummer")

            builder.periode(
                periode = Periode.ÅpenPeriode(utbetalesTilFom),
                verdi = utbetalesTil,
            )
        }
        return builder.build()
    }
}
