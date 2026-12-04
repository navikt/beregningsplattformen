package no.nav.utbetaling.beregning.skattekort.intern

import libs.database.TransactionProvider
import libs.log.secureLog

internal class SkattekortService(
    private val transactionProvider: TransactionProvider,
    private val skattekortKlient: SkattekortKlient,
) {
    suspend fun bestillSkattekort(request: SkattekortBestillingRequest) {
        validerPersonidentOgAar(request.personIdent, request.aar)
        skattekortKlient.bestillSkattekort(request)
    }

    fun behandleSkattekortBestilling(skattekortBestillingResponse: SkattekortBestillingResponse) {
        validerPersonidentOgAar(skattekortBestillingResponse.fnr, skattekortBestillingResponse.inntektsaar)
        // TODO: Hent lagrede skattekort på personident via repository-et.
        val skattekort = skattekortBestillingResponse.toSkattekort()
        // TODO: Lagre det mappede skattekortet.
        secureLog.info(
            "Mottat skattekort for ${skattekort.personident} for år ${skattekort.inntektsaar} med opplysninger: $skattekort",
        )

        secureLog.info("Mottok skattekort for ${skattekort.personident} for år ${skattekort.inntektsaar} fra ${skattekort.kilde}")
    }

    private fun validerPersonidentOgAar(
        personident: String,
        inntektsaar: Int,
    ) {
        require(personident.length == 11 && personident.all { it in '0'..'9' }) { "Personident må bestå av 11 sifre" }
        require(inntektsaar in 1900..9999) { "Ugyldig inntektsår" }
    }
}
