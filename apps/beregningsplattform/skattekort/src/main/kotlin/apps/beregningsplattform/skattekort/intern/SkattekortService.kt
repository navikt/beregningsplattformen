package apps.beregningsplattform.skattekort.intern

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
}
