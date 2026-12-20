package libs.oppdrag

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import libs.domene.identifikator.Personidentifikator
import libs.oppdrag.hjelpefunksjoner.Filhjelper

class InnsendingTest :
    FunSpec({
        val xml = Filhjelper.lesFil("xml/OpphørAvEksisterendeLinje.xml")

        test("Utbetaling får oppdragId og gjelder fra XML-en") {
            val innsending = Innsending.fraXml(xml)

            innsending.shouldBeInstanceOf<Innsending.Utbetaling>()
            innsending.oppdragId shouldBe OppdragId(Fagområde("AAP"), FagsystemId("HV2610060116"))
            innsending.gjelder shouldBe Personidentifikator("03909998637")
        }

        test("Simulering får oppdragId og gjelder fra XML-en") {
            val innsending = Innsending.fraXml(xml.replace("<kodeAksjon>1</kodeAksjon>", "<kodeAksjon>3</kodeAksjon>"))

            innsending.shouldBeInstanceOf<Innsending.Simulering>()
            innsending.oppdragId shouldBe OppdragId(Fagområde("AAP"), FagsystemId("HV2610060116"))
            innsending.gjelder shouldBe Personidentifikator("03909998637")
        }

        test("Oppdrag uten fagsystemId gir UgyldigInnsending") {
            val innsending = Innsending.fraXml(xml.replace("<fagsystemId>HV2610060116</fagsystemId>", ""))

            innsending.shouldBeInstanceOf<Innsending.UgyldigInnsending>()
            innsending.feil.message shouldBe "Innsendingen har ugyldig 'fagsystemId': null"
        }

        test("XML som ikke kan tolkes gir UgyldigInnsending") {
            val innsending = Innsending.fraXml("dette er ikke xml")

            innsending.shouldBeInstanceOf<Innsending.UgyldigInnsending>()
            innsending.feil.message shouldBe "XML nummer 1 er ikke en gyldig XML!"
        }
    })
