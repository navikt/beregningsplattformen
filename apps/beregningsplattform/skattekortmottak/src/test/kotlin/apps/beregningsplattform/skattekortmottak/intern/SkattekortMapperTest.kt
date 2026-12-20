package apps.beregningsplattform.skattekortmottak.intern

import java.math.BigDecimal
import java.time.LocalDate

import apps.beregningsplattform.skattekortmottak.TestUtil
import apps.beregningsplattform.skattekortmottak.TestUtil.readFromResource
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import libs.domene.skattekort.ForskuddstrekkKode
import libs.domene.skattekort.ForskuddstrekkType
import libs.domene.skattekort.Tilleggsopplysning
import libs.kotlinx.KotlinxJson

internal class SkattekortMapperTest :
    FunSpec({

        val respons =
            SkattekortBestillingResponse(
                id = 102,
                fnr = TestUtil.SYNTETISK_PERSONIDENT,
                inntektsaar = 2026,
                kilde = "SKE",
                identifikator = 42,
                utstedtDato = LocalDate.of(2026, 1, 1),
                resultatForSkattekort = null,
                tilleggsopplysningList = listOf("oppholdPaaSvalbard"),
                forskuddstrekkList =
                    listOf(
                        ForskuddstrekkResponse(
                            trekkode = "loennFraNAV",
                            trekktabell = TabellkortResponse("8000", BigDecimal("25.75"), BigDecimal("10.5")),
                        ),
                        ForskuddstrekkResponse(
                            trekkode = "pensjonFraNAV",
                            prosentkort = ProsentkortResponse(BigDecimal("30.50")),
                        ),
                        ForskuddstrekkResponse(
                            trekkode = "ufoeretrygdFraNAV",
                            frikort = FrikortResponse(100000),
                        ),
                    ),
            )

        test("mapper tabellkort, prosentkort og frikort til domenemodellen") {
            val skattekort = respons.toSkattekort()

            skattekort.personident shouldBe respons.fnr
            skattekort.id shouldBe null
            skattekort.inntektsaar shouldBe respons.inntektsaar
            skattekort.kilde shouldBe respons.kilde
            skattekort.identifikator shouldBe respons.identifikator
            skattekort.utstedtDato shouldBe respons.utstedtDato
            skattekort.tilleggsopplysning shouldBe setOf(Tilleggsopplysning.OPPHOLD_PAA_SVALBARD)
            skattekort.forskuddsTrekk.map { it.typeForskuddsTrekk } shouldBe
                listOf(ForskuddstrekkType.TABELLKORT, ForskuddstrekkType.PROSENTKORT, ForskuddstrekkType.FRIKORT)
            skattekort.forskuddsTrekk[0].trekkKode shouldBe ForskuddstrekkKode.LOENN_FRA_NAV
            skattekort.forskuddsTrekk[0].trekktabell shouldBe "8000"
            skattekort.forskuddsTrekk[0].prosentsats shouldBe BigDecimal("25.75")
            skattekort.forskuddsTrekk[0].antallMndForTrekk shouldBe BigDecimal("10.5")
            skattekort.forskuddsTrekk[1].prosentsats shouldBe BigDecimal("30.50")
            skattekort.forskuddsTrekk[2].frikortBelop shouldBe 100000
        }

        test("skal deserialisere en uavhengig JSON-kontrakt med dato og desimaltall") {
            val respons = KotlinxJson.decodeFromString<SkattekortBestillingResponse>("motta-skattekort-bestilling.json".readFromResource())
            val skattekort = respons.toSkattekort()

            skattekort.personident shouldBe TestUtil.SYNTETISK_PERSONIDENT
            skattekort.inntektsaar shouldBe 2026
            skattekort.identifikator shouldBe 42
            skattekort.kilde shouldBe "SKE"
            skattekort.utstedtDato shouldBe LocalDate.of(2026, 1, 15)
            skattekort.forskuddsTrekk.single().prosentsats shouldBe BigDecimal("25.75")
            skattekort.forskuddsTrekk.single().antallMndForTrekk shouldBe BigDecimal("10.5")
            skattekort.svalbard() shouldBe true
        }

        val tabell = respons.forskuddstrekkList[0]
        val prosent = respons.forskuddstrekkList[1]
        val frikort = respons.forskuddstrekkList[2]
        val tabellkort = requireNotNull(tabell.trekktabell)

        mapOf(
            "ingen" to ForskuddstrekkResponse("loennFraNAV"),
            "tabell og frikort" to tabell.copy(frikort = frikort.frikort),
            "tabell og prosent" to tabell.copy(prosentkort = prosent.prosentkort),
            "prosent og frikort" to prosent.copy(frikort = frikort.frikort),
            "alle tre" to tabell.copy(prosentkort = prosent.prosentkort, frikort = frikort.frikort),
        ).forEach { (beskrivelse, trekk) ->
            test("skal avvise $beskrivelse som trekktyper") {
                shouldThrow<IllegalArgumentException> {
                    respons.copy(forskuddstrekkList = listOf(trekk)).toSkattekort()
                }.message shouldBe "Forskuddstrekk må ha nøyaktig én trekktype"
            }
        }

        listOf("", " ", "\t").forEachIndexed { indeks, nummer ->
            test("skal avvise blankt tabellnummer variant $indeks") {
                shouldThrow<IllegalArgumentException> {
                    respons
                        .copy(forskuddstrekkList = listOf(tabell.copy(trekktabell = tabellkort.copy(tabellnummer = nummer))))
                        .toSkattekort()
                }.message shouldBe "Tabellnummer mangler"
            }
        }

        listOf("tabellkort", "prosentkort").forEach { type ->
            fun trekk(
                sats: String = "25.75",
                maaneder: String = "10.5",
            ): ForskuddstrekkResponse =
                if (type == "tabellkort") {
                    tabell.copy(trekktabell = tabellkort.copy(prosentSats = BigDecimal(sats), antallMaanederForTrekk = BigDecimal(maaneder)))
                } else {
                    prosent.copy(prosentkort = ProsentkortResponse(BigDecimal(sats), BigDecimal(maaneder)))
                }

            listOf("0", "100", "25.7500").forEach { sats ->
                test("skal bevare gyldig prosentsats $sats i $type") {
                    respons
                        .copy(forskuddstrekkList = listOf(trekk(sats = sats)))
                        .toSkattekort()
                        .forskuddsTrekk
                        .single()
                        .prosentsats shouldBe BigDecimal(sats)
                }
            }
            listOf("-0.01", "100.01", "1.001").forEach { sats ->
                test("skal avvise prosentsats $sats i $type") {
                    shouldThrow<IllegalArgumentException> {
                        respons.copy(forskuddstrekkList = listOf(trekk(sats = sats))).toSkattekort()
                    }.message shouldBe "Ugyldig prosentsats"
                }
            }
            listOf("0.1", "12", "10.500").forEach { maaneder ->
                test("skal bevare gyldig antall trekkmåneder $maaneder i $type") {
                    respons
                        .copy(forskuddstrekkList = listOf(trekk(maaneder = maaneder)))
                        .toSkattekort()
                        .forskuddsTrekk
                        .single()
                        .antallMndForTrekk shouldBe BigDecimal(maaneder)
                }
            }
            listOf("-0.1", "0", "12.1", "10.55").forEach { maaneder ->
                test("skal avvise antall trekkmåneder $maaneder i $type") {
                    shouldThrow<IllegalArgumentException> {
                        respons.copy(forskuddstrekkList = listOf(trekk(maaneder = maaneder))).toSkattekort()
                    }.message shouldBe "Ugyldig antall trekkmåneder"
                }
            }
        }

        test("skal tillate prosentkort uten trekkmåneder") {
            respons
                .copy(forskuddstrekkList = listOf(prosent))
                .toSkattekort()
                .forskuddsTrekk
                .single()
                .antallMndForTrekk shouldBe null
        }

        listOf(null, 0, Int.MAX_VALUE).forEach { beloep ->
            test("skal bevare frikortbeløp $beloep") {
                respons
                    .copy(forskuddstrekkList = listOf(frikort.copy(frikort = FrikortResponse(beloep))))
                    .toSkattekort()
                    .forskuddsTrekk
                    .single()
                    .frikortBelop shouldBe beloep
            }
        }
        test("skal avvise negativt frikortbeløp") {
            shouldThrow<IllegalArgumentException> {
                respons.copy(forskuddstrekkList = listOf(frikort.copy(frikort = FrikortResponse(-1)))).toSkattekort()
            }.message shouldBe "Ugyldig frikortbeløp"
        }

        mapOf(
            "loennFraHovedarbeidsgiver" to ForskuddstrekkKode.LOENN_FRA_HOVEDARBEIDSGIVER,
            "loennFraBiarbeidsgiver" to ForskuddstrekkKode.LOENN_FRA_BIARBEIDSGIVER,
            "loennFraNAV" to ForskuddstrekkKode.LOENN_FRA_NAV,
            "pensjon" to ForskuddstrekkKode.PENSJON,
            "pensjonFraNAV" to ForskuddstrekkKode.PENSJON_FRA_NAV,
            "loennTilUtenrikstjenestemann" to ForskuddstrekkKode.LOENN_TIL_UTENRIKSTJENESTEMANN,
            "loennKunTrygdeavgiftTilUtenlandskBorger" to ForskuddstrekkKode.LOENN_KUN_TRYGDEAVGIFT_TIL_UTENLANDSK_BORGER,
            "loennKunTrygdeavgiftTilUtenlandskBorgerSomGrensegjenger" to
                ForskuddstrekkKode.LOENN_KUN_TRYGDEAVGIFT_TIL_UTENLANDSK_BORGER_SOM_GRENSEGJENGER,
            "ufoeretrygdFraNAV" to ForskuddstrekkKode.UFOERETRYGD_FRA_NAV,
            "ufoereytelserFraAndre" to ForskuddstrekkKode.UFOEREYTELSER_FRA_ANDRE,
            "introduksjonsstoenad" to ForskuddstrekkKode.INTRODUKSJONSSTOENAD,
        ).forEach { (kode, forventet) ->
            test("skal mappe trekkoden $kode") {
                respons
                    .copy(forskuddstrekkList = listOf(prosent.copy(trekkode = kode)))
                    .toSkattekort()
                    .forskuddsTrekk
                    .single()
                    .trekkKode shouldBe forventet
            }
        }
        mapOf(
            "oppholdPaaSvalbard" to Tilleggsopplysning.OPPHOLD_PAA_SVALBARD,
            "oppholdITiltakssone" to Tilleggsopplysning.OPPHOLD_I_TILTAKSSONE,
            "kildeskattpensjonist" to Tilleggsopplysning.KILDESKATT_PENSJONIST,
            "kildeskattPaaLoenn" to Tilleggsopplysning.KILDESKATT_PAA_LOENN,
        ).forEach { (kode, forventet) ->
            test("skal mappe og deduplisere tilleggsopplysningen $kode") {
                respons
                    .copy(tilleggsopplysningList = listOf(kode, kode))
                    .toSkattekort()
                    .tilleggsopplysning shouldBe setOf(forventet)
            }
        }
        listOf("", "ukjent").forEach { kode ->
            test("skal avvise ukjent trekkode '$kode' som ugyldig input") {
                shouldThrow<IllegalArgumentException> {
                    respons.copy(forskuddstrekkList = listOf(prosent.copy(trekkode = kode))).toSkattekort()
                }.message shouldBe "Ukjent trekkode"
            }
            test("skal avvise ukjent tilleggsopplysning '$kode' som ugyldig input") {
                shouldThrow<IllegalArgumentException> {
                    respons.copy(tilleggsopplysningList = listOf(kode)).toSkattekort()
                }.message shouldBe "Ukjent tilleggsopplysning"
            }
        }

        test("skal tillate tomme trekklister og manglende valgfrie opplysninger") {
            val skattekort =
                respons
                    .copy(
                        identifikator = null,
                        utstedtDato = null,
                        forskuddstrekkList = emptyList(),
                        tilleggsopplysningList = emptyList(),
                    ).toSkattekort()

            skattekort.identifikator shouldBe null
            skattekort.utstedtDato shouldBe null
            skattekort.forskuddsTrekk shouldBe emptyList()
            skattekort.tilleggsopplysning shouldBe emptySet()
            skattekort.svalbard() shouldBe false
            skattekort.tiltakssone() shouldBe false
        }
    })
