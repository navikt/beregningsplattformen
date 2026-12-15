package apps.beregningsplattform.skattekort.intern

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
        require(skattekortBestillingResponse.id > 0) { "Ugyldig skattekort-ID fra avsender" }
        require(skattekortBestillingResponse.forskuddstrekkList.isNotEmpty()) { "Mottatt skattekort mangler forskuddstrekk" }
        val skattekort = skattekortBestillingResponse.toSkattekort()
        transaction {
            SkattekortRepository.lagreMottatt(this, skattekort, skattekortBestillingResponse.id)
        }
    }
}
