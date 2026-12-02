package libs.oppdrag

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import libs.oppdrag.hjelpefunksjoner.Filhjelper
import libs.oppdrag.hjelpefunksjoner.assertSammeOppførselOmHverEnkeltLinjeKommerIEgenInnsending
import libs.oppdrag.hjelpefunksjoner.satser
import libs.oppdrag.intern.FraXmlFormat
import libs.tid.februar
import libs.tid.mars
import libs.tid.til

class OppdragstidslinjeFraJSONTest :
    FunSpec({
        test("Tolker oppdrag med komplisert kjeding") {
            val json = Filhjelper.lesFil("json/oppdrag_med_komplisert_kjeding.json")
            val oppdrag = FraXmlFormat.oppdrag110FraJson(json).values
            oppdrag.size shouldBe 1

            val resultat = FraXmlFormat.opprett(oppdrag.single())
            resultat.tidslinjer.values
                .first()
                .first()
                .second.vedtakssats
                ?.opplysning shouldBe
                Sats(verdi = java.math.BigDecimal("974"), satsType = "DAG")

            (Oppdrag.fraJson(json) is Oppdrag.Utbetaling) shouldBe true

            assertSammeOppførselOmHverEnkeltLinjeKommerIEgenInnsending(oppdrag.single()) { resultat ->
                resultat.satser() shouldBe
                    mapOf(
                        1.februar(2026) til 14.februar(2026) to setOf(974),
                        15.februar(2026) til 21.februar(2026) to setOf(1001),
                        24.februar(2026) til 26.februar(2026) to setOf(1021),
                        27.februar(2026) til 2.mars(2026) to setOf(742),
                    )
            }
        }
    })
