package libs.beregning

import java.math.BigDecimal

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

class DelberegningslinjeTest :
    FunSpec({
        test("Ikke-bokførende injer skal ikke påvirke sum") {
            val noEkstraInfo = emptySet<EkstraInfo>()
            val datoIntervall = DatoIntervall("2026-04-02", "2026-04-02")

            val ytelse = Delberegningslinje(DelberegningType.YTELSE, BigDecimal.valueOf(100), noEkstraInfo)
            val skatt = Delberegningslinje(DelberegningType.SKATT, BigDecimal.valueOf(-30), noEkstraInfo)
            val frikortBruk = Delberegningslinje(DelberegningType.FRIKORT_BRUK, BigDecimal.valueOf(30), noEkstraInfo)

            DelberegningType.YTELSE.bokforende shouldBe true
            DelberegningType.FRIKORT_BRUK.bokforende shouldBe false
            frikortBruk.bokforende shouldBe false

            val table = Delberegning(null, null, null, listOf(ytelse, skatt, frikortBruk), datoIntervall)
            table.sum shouldBe BigDecimal.valueOf(70)
            table.sums.beloep shouldBe BigDecimal.valueOf(70)
            table.sumColumn shouldBe listOf(BigDecimal.valueOf(100), BigDecimal.valueOf(-30), BigDecimal.ZERO)
        }
    })
