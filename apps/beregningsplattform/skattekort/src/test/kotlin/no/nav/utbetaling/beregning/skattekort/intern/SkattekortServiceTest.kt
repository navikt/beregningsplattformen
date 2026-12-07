package no.nav.utbetaling.beregning.skattekort.intern

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.mockk.Runs
import io.mockk.clearMocks
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.just
import io.mockk.mockk
import libs.kotlinx.KotlinxJson
import org.jdbi.v3.core.Handle

import no.nav.utbetaling.beregning.skattekort.TestUtil.readFromResource

internal class SkattekortServiceTest :
    FunSpec({
        val transaction = mockk<(Handle.() -> Unit) -> Unit>()
        val skattekortKlient = mockk<SkattekortKlient>()
        val skattekortService = SkattekortService(transaction, skattekortKlient)

        beforeEach {
            clearMocks(skattekortKlient)
        }

        test("gyldig bestilling sendes til skattekortklienten én gang") {
            val bestilling = KotlinxJson.decodeFromString<SkattekortBestillingRequest>("bestill-skattekort.json".readFromResource())
            coEvery { skattekortKlient.bestillSkattekort(any()) } just Runs

            skattekortService.bestillSkattekort(bestilling)

            coVerify(exactly = 1) { skattekortKlient.bestillSkattekort(bestilling) }
        }

        test("ugyldig personident eller år avvises før skattekortklienten kalles") {
            val bestilling = KotlinxJson.decodeFromString<SkattekortBestillingRequest>("bestill-skattekort.json".readFromResource())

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
            val respons = KotlinxJson.decodeFromString<SkattekortBestillingResponse>("motta-skattekort-bestilling.json".readFromResource())

            skattekortService.behandleSkattekortBestilling(respons)

            coVerify(exactly = 0) { skattekortKlient.bestillSkattekort(any()) }
        }
    })
