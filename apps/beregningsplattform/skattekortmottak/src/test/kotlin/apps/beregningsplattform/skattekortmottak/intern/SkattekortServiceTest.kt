package apps.beregningsplattform.skattekortmottak.intern

import apps.beregningsplattform.skattekortmottak.TestUtil.SYNTETISK_PERSONIDENT
import apps.beregningsplattform.skattekortmottak.TestUtil.readFromResource
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.mockk.Runs
import io.mockk.clearMocks
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import libs.kotlinx.KotlinxJson
import org.jdbi.v3.core.Handle

internal class SkattekortServiceTest :
    FunSpec({
        val transaction = mockk<(Handle.() -> Unit) -> Unit>()
        val skattekortKlient = mockk<SkattekortKlient>()
        val skattekortService = SkattekortService(transaction, skattekortKlient)
        val bestilling = SkattekortBestillingRequest(personIdent = SYNTETISK_PERSONIDENT, aar = 2026)

        beforeEach {
            clearMocks(skattekortKlient)
        }

        test("gyldig bestilling sendes til skattekortklienten én gang") {
            coEvery { skattekortKlient.bestillSkattekort(any()) } just Runs

            skattekortService.bestillSkattekort(bestilling)

            coVerify(exactly = 1) { skattekortKlient.bestillSkattekort(bestilling) }
        }

        test("ugyldig personident eller år avvises før skattekortklienten kalles") {
            listOf(
                bestilling.copy(personIdent = ""),
                bestilling.copy(aar = 1899),
            ).forEach { ugyldigBestilling ->
                shouldThrow<IllegalArgumentException> {
                    skattekortService.bestillSkattekort(ugyldigBestilling)
                }
            }

            coVerify(exactly = 0) { skattekortKlient.bestillSkattekort(any()) }
        }

        test("mottak av skattekort prosesserer lagring av skattekort") {
            every { transaction(any()) } just Runs
            val respons = KotlinxJson.decodeFromString<SkattekortBestillingResponse>("motta-skattekort-bestilling.json".readFromResource())

            skattekortService.behandleSkattekortBestilling(respons)

            coVerify(exactly = 0) { skattekortKlient.bestillSkattekort(any()) }
        }
    })
