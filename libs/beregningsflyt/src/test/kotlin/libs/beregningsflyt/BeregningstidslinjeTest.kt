package libs.beregningsflyt

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import libs.beregningsflyt.testhjelpere.opplysninger
import libs.oppdrag.Opplysninger
import libs.tid.Tidslinje
import libs.tid.desember
import libs.tid.februar
import libs.tid.januar
import libs.tid.november
import libs.tid.til

class BeregningstidslinjeTest :
    FunSpec({

        test("beregningstidslinje som spenner over mange år") {
            val periode = 31.desember(2018) til 31.desember(2026)
            val opplysninger = opplysninger()
            val tidslinje =
                Tidslinje
                    .Builder<Map<Oppdragsidentifikator, List<Opplysninger>>>()
                    .periode(periode, mapOf(Oppdragsidentifikator(opplysninger.fagområde, opplysninger.fagsystemId) to listOf(opplysninger)))
                    .build()

            val beregningstidslinje =
                beregningstidslinje(
                    beregningsperiode = periode,
                    tidslinje = tidslinje,
                    beregningstidspunkt = 2.januar(2026).atStartOfDay(),
                    trekk = emptyList(),
                    relaterteBeregninger = emptyList(),
                    skattekort = null,
                )

            tidslinje.single().first shouldBe periode
            beregningstidslinje.map { it.first } shouldBe
                listOf(
                    31.desember(2018) til 31.desember(2018),
                    1.januar(2019) til 31.desember(2019),
                    1.januar(2020) til 31.desember(2020),
                    1.januar(2021) til 31.desember(2021),
                    1.januar(2022) til 31.desember(2022),
                    1.januar(2023) til 31.desember(2023),
                    1.januar(2024) til 31.desember(2024),
                    1.januar(2025) til 30.november(2025),
                    1.desember(2025) til 31.desember(2025), // Splittes i egen måned på grunn av skattekortoppdeling
                    1.januar(2026) til 31.januar(2026), // Splittes i egen måned på grunn av skattekortoppdeling
                    1.februar(2026) til 31.desember(2026),
                )
        }
    })
