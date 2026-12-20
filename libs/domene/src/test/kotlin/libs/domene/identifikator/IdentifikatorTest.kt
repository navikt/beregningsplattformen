package libs.domene.identifikator

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

class IdentifikatorTest :
    FunSpec({
        test("personidentifikator bevarer innledende nuller og verdilikhet") {
            val fnr = Personidentifikator("00000000000")
            fnr.identifikator shouldBe "00000000000"
            fnr shouldBe Personidentifikator("00000000000")
            fnr.hashCode() shouldBe Personidentifikator("00000000000").hashCode()
        }

        test("flyttingen bevarer mulige betalingsmottakere") {
            fun type(mottaker: UtbetalesTil): String =
                when (mottaker) {
                    is Personidentifikator -> "person"
                    is Organisasjonsnummer -> "organisasjon"
                }

            type(Personidentifikator("00000000000")) shouldBe "person"
            type(Organisasjonsnummer("000000000")) shouldBe "organisasjon"
            val gjelder: Gjelder = Personidentifikator("00000000000")
            val refusjon: RefunderesTil = Organisasjonsnummer("000000000")
            gjelder shouldBe Personidentifikator("00000000000")
            refusjon shouldBe Organisasjonsnummer("000000000")
        }
    })
