package apps.beregningsplattform.skattekortmottak.intern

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
        val kildeId = skattekortBestillingResponse.id
        val harForskuddstrekk = skattekortBestillingResponse.forskuddstrekkList.isNotEmpty()
        require(kildeId == null || kildeId > 0) { "Ugyldig skattekort-ID fra avsender" }
        require(!harForskuddstrekk || kildeId != null) { "Skattekort-ID fra avsender mangler" }
        val skattekort = skattekortBestillingResponse.toSkattekort()
        transaction {
            SkattekortRepository.lagreMottatt(this, skattekort, kildeId)
        }
    }
}
