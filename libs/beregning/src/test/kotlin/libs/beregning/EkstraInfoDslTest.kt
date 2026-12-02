package libs.beregning

import java.math.BigDecimal

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import libs.beregning.EkstraInfoDsl.skjult
import libs.beregning.EkstraInfoDsl.verdi
import libs.beregning.aktoer.AktoerId
import libs.beregning.oppdrag.OppdragId

class EkstraInfoDslTest :
    FunSpec({
        test("skal gjengi eksplisitte ID-verdier som talltekst") {
            ("oppdrag" verdi OppdragId(42).id) shouldBe ("oppdrag" to EkstraInfoValue("42"))
            ("mottaker" verdi AktoerId(999).id) shouldBe ("mottaker" to EkstraInfoValue("999"))
        }

        test("skal bevare null for manglende ID") {
            val mottaker: AktoerId? = null

            ("mottaker" verdi mottaker?.id) shouldBe ("mottaker" to EkstraInfoValue("null"))
        }

        test("skal markere eksplisitte ID-verdier som skjulte") {
            ("mottaker" skjult AktoerId(999).id) shouldBe ("mottaker" to EkstraInfoValue("999", skjult = true))
        }

        test("skal gjengi desimaltall uten eksponent") {
            ("sats" verdi BigDecimal("1E+3")) shouldBe ("sats" to EkstraInfoValue("1000"))
        }
    })
