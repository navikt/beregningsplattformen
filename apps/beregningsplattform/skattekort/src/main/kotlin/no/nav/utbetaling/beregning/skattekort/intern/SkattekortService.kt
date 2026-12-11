package no.nav.utbetaling.beregning.skattekort.intern

import libs.log.sensitive
import org.jdbi.v3.core.Handle

internal class SkattekortService(
    private val transaction: (Handle.() -> Unit) -> Unit,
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
        sensitive.info(
            "Mottat skattekort for ${skattekort.personident} for år ${skattekort.inntektsaar} med opplysninger: $skattekort",
        )

        sensitive.info("Mottok skattekort for ${skattekort.personident} for år ${skattekort.inntektsaar} fra ${skattekort.kilde}")
    }

    private fun validerPersonidentOgAar(
        personident: String,
        inntektsaar: Int,
    ) {
        require(personident.length == 11 && personident.all { it in '0'..'9' }) { "Personident må bestå av 11 sifre" }
        require(inntektsaar in 1900..9999) { "Ugyldig inntektsår" }
    }
}
