package libs.oppdrag.intern

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import libs.oppdrag.Oppdrag
import libs.oppdrag.hjelpefunksjoner.Filhjelper
import libs.oppdrag.hjelpefunksjoner.linje
import libs.oppdrag.hjelpefunksjoner.oppdrag110
import libs.tid.januar

class MetrikkerTest :
    FunSpec({

        fun forekomst(
            felt: String,
            tags: Map<String, String>,
        ) = Oppdrag.Metrikk.Forekomst(
            tags = mapOf("kodeKlassifik" to "") + tags + ("felt" to felt),
        )

        fun datometrikk(periodetype: String) =
            Oppdrag.Metrikk(
                navn = "innsendte_datoer",
                forekomster =
                    listOf("datoOppdragGjelderFom", "datoEnhetFom").map { datofelt ->
                        Oppdrag.Metrikk.Forekomst(
                            tags =
                                mapOf(
                                    "datofelt" to datofelt,
                                    "nivaa" to "Oppdrag",
                                    "fagomraade" to "AAP",
                                    "klassekode" to "",
                                    "periodetype" to periodetype,
                                    "verdi" to "Foer",
                                ),
                        )
                    },
            )

        test("Metrikker fra XML & JSON") {
            val xml = Filhjelper.lesFil("xml/NyttOppdragMedSkyldner.xml")
            val json = Filhjelper.lesFil("json/oppdrag_med_komplisert_kjeding.json")

            val jsonMetrikker = Oppdrag.fraJson(json).metrikker
            val xmlMetrikker = Oppdrag.fraXml(xml).metrikker

            val metrikker = jsonMetrikker + xmlMetrikker

            val forventetJsonMetrikk =
                Oppdrag.Metrikk(
                    navn = "innsendte_felt",
                    forekomster =
                        listOf(
                            forekomst(felt = "oppdrag_110_kodeAksjon", tags = mapOf("kodeFagomraade" to "AAP", "verdi" to "1")),
                            forekomst(felt = "oppdrag_110_kodeEndring", tags = mapOf("kodeFagomraade" to "AAP", "verdi" to "ENDR")),
                            forekomst(felt = "oppdrag_110_kodeFagomraade", tags = mapOf("kodeFagomraade" to "AAP", "verdi" to "AAP")),
                            forekomst(felt = "oppdrag_110_fagsystemId", tags = mapOf("kodeFagomraade" to "AAP", "verdi" to "skjult")),
                            forekomst(felt = "oppdrag_110_utbetFrekvens", tags = mapOf("kodeFagomraade" to "AAP", "verdi" to "MND")),
                            forekomst(felt = "oppdrag_110_oppdragGjelderId", tags = mapOf("kodeFagomraade" to "AAP", "verdi" to "skjult")),
                            forekomst(felt = "oppdrag_110_datoOppdragGjelderFom", tags = mapOf("kodeFagomraade" to "AAP", "verdi" to "skjult")),
                            forekomst(felt = "oppdrag_110_saksbehId", tags = mapOf("kodeFagomraade" to "AAP", "verdi" to "skjult")),
                            forekomst(felt = "oppdrag_110_avstemming_115_kodeKomponent", tags = mapOf("kodeFagomraade" to "AAP", "verdi" to "AAP")),
                            forekomst(felt = "oppdrag_110_avstemming_115_nokkelAvstemming", tags = mapOf("kodeFagomraade" to "AAP", "verdi" to "skjult")),
                            forekomst(felt = "oppdrag_110_avstemming_115_tidspktMelding", tags = mapOf("kodeFagomraade" to "AAP", "verdi" to "skjult")),
                            forekomst(felt = "oppdrag_110_oppdrags_enhet_120_typeEnhet", tags = mapOf("kodeFagomraade" to "AAP", "verdi" to "BOS")),
                            forekomst(felt = "oppdrag_110_oppdrags_enhet_120_enhet", tags = mapOf("kodeFagomraade" to "AAP", "verdi" to "skjult")),
                            forekomst(felt = "oppdrag_110_oppdrags_linje_150_kodeEndringLinje", tags = mapOf("kodeFagomraade" to "AAP", "kodeKlassifik" to "AAPUAA", "verdi" to "NY")),
                            forekomst(felt = "oppdrag_110_oppdrags_linje_150_vedtakId", tags = mapOf("kodeFagomraade" to "AAP", "kodeKlassifik" to "AAPUAA", "verdi" to "skjult")),
                            forekomst(felt = "oppdrag_110_oppdrags_linje_150_delytelseId", tags = mapOf("kodeFagomraade" to "AAP", "kodeKlassifik" to "AAPUAA", "verdi" to "skjult")),
                            forekomst(felt = "oppdrag_110_oppdrags_linje_150_kodeKlassifik", tags = mapOf("kodeFagomraade" to "AAP", "kodeKlassifik" to "AAPUAA", "verdi" to "AAPUAA")),
                            forekomst(felt = "oppdrag_110_oppdrags_linje_150_datoVedtakFom", tags = mapOf("kodeFagomraade" to "AAP", "kodeKlassifik" to "AAPUAA", "verdi" to "skjult")),
                            forekomst(felt = "oppdrag_110_oppdrags_linje_150_datoVedtakTom", tags = mapOf("kodeFagomraade" to "AAP", "kodeKlassifik" to "AAPUAA", "verdi" to "skjult")),
                            forekomst(felt = "oppdrag_110_oppdrags_linje_150_sats", tags = mapOf("kodeFagomraade" to "AAP", "kodeKlassifik" to "AAPUAA", "verdi" to "skjult")),
                            forekomst(felt = "oppdrag_110_oppdrags_linje_150_fradragTillegg", tags = mapOf("kodeFagomraade" to "AAP", "kodeKlassifik" to "AAPUAA", "verdi" to "T")),
                            forekomst(felt = "oppdrag_110_oppdrags_linje_150_typeSats", tags = mapOf("kodeFagomraade" to "AAP", "kodeKlassifik" to "AAPUAA", "verdi" to "DAG")),
                            forekomst(felt = "oppdrag_110_oppdrags_linje_150_brukKjoreplan", tags = mapOf("kodeFagomraade" to "AAP", "kodeKlassifik" to "AAPUAA", "verdi" to "N")),
                            forekomst(felt = "oppdrag_110_oppdrags_linje_150_saksbehId", tags = mapOf("kodeFagomraade" to "AAP", "kodeKlassifik" to "AAPUAA", "verdi" to "skjult")),
                            forekomst(felt = "oppdrag_110_oppdrags_linje_150_utbetalesTilId", tags = mapOf("kodeFagomraade" to "AAP", "kodeKlassifik" to "AAPUAA", "verdi" to "skjult")),
                            forekomst(felt = "oppdrag_110_oppdrags_linje_150_henvisning", tags = mapOf("kodeFagomraade" to "AAP", "kodeKlassifik" to "AAPUAA", "verdi" to "skjult")),
                            forekomst(felt = "oppdrag_110_oppdrags_linje_150_refFagsystemId", tags = mapOf("kodeFagomraade" to "AAP", "kodeKlassifik" to "AAPUAA", "verdi" to "skjult")),
                            forekomst(felt = "oppdrag_110_oppdrags_linje_150_vedtakssats_157_vedtakssats", tags = mapOf("kodeFagomraade" to "AAP", "kodeKlassifik" to "AAPUAA", "verdi" to "skjult")),
                            forekomst(felt = "oppdrag_110_oppdrags_linje_150_attestant_180_attestantId", tags = mapOf("kodeFagomraade" to "AAP", "kodeKlassifik" to "AAPUAA", "verdi" to "skjult")),
                            forekomst(felt = "oppdrag_110_oppdrags_linje_150_refDelytelseId", tags = mapOf("kodeFagomraade" to "AAP", "kodeKlassifik" to "AAPUAA", "verdi" to "skjult")),
                        ),
                )

            val forventetXmlMetrikk =
                Oppdrag.Metrikk(
                    navn = "innsendte_felt",
                    forekomster =
                        listOf(
                            forekomst(felt = "oppdrag_110_kodeAksjon", tags = mapOf("kodeFagomraade" to "AAP", "verdi" to "1")),
                            forekomst(felt = "oppdrag_110_kodeEndring", tags = mapOf("kodeFagomraade" to "AAP", "verdi" to "NY")),
                            forekomst(felt = "oppdrag_110_kodeFagomraade", tags = mapOf("kodeFagomraade" to "AAP", "verdi" to "AAP")),
                            forekomst(felt = "oppdrag_110_fagsystemId", tags = mapOf("kodeFagomraade" to "AAP", "verdi" to "skjult")),
                            forekomst(felt = "oppdrag_110_utbetFrekvens", tags = mapOf("kodeFagomraade" to "AAP", "verdi" to "MND")),
                            forekomst(felt = "oppdrag_110_oppdragGjelderId", tags = mapOf("kodeFagomraade" to "AAP", "verdi" to "skjult")),
                            forekomst(felt = "oppdrag_110_datoOppdragGjelderFom", tags = mapOf("kodeFagomraade" to "AAP", "verdi" to "skjult")),
                            forekomst(felt = "oppdrag_110_saksbehId", tags = mapOf("kodeFagomraade" to "AAP", "verdi" to "skjult")),
                            forekomst(felt = "oppdrag_110_avstemming_115_kodeKomponent", tags = mapOf("kodeFagomraade" to "AAP", "verdi" to "AAP")),
                            forekomst(felt = "oppdrag_110_avstemming_115_nokkelAvstemming", tags = mapOf("kodeFagomraade" to "AAP", "verdi" to "skjult")),
                            forekomst(felt = "oppdrag_110_avstemming_115_tidspktMelding", tags = mapOf("kodeFagomraade" to "AAP", "verdi" to "skjult")),
                            forekomst(felt = "oppdrag_110_oppdrags_enhet_120_typeEnhet", tags = mapOf("kodeFagomraade" to "AAP", "verdi" to "BOS")),
                            forekomst(felt = "oppdrag_110_oppdrags_enhet_120_enhet", tags = mapOf("kodeFagomraade" to "AAP", "verdi" to "skjult")),
                            forekomst(felt = "oppdrag_110_oppdrags_linje_150_kodeEndringLinje", tags = mapOf("kodeFagomraade" to "AAP", "kodeKlassifik" to "AAPUAA", "verdi" to "NY")),
                            forekomst(felt = "oppdrag_110_oppdrags_linje_150_vedtakId", tags = mapOf("kodeFagomraade" to "AAP", "kodeKlassifik" to "AAPUAA", "verdi" to "skjult")),
                            forekomst(felt = "oppdrag_110_oppdrags_linje_150_delytelseId", tags = mapOf("kodeFagomraade" to "AAP", "kodeKlassifik" to "AAPUAA", "verdi" to "skjult")),
                            forekomst(felt = "oppdrag_110_oppdrags_linje_150_kodeKlassifik", tags = mapOf("kodeFagomraade" to "AAP", "kodeKlassifik" to "AAPUAA", "verdi" to "AAPUAA")),
                            forekomst(felt = "oppdrag_110_oppdrags_linje_150_datoVedtakFom", tags = mapOf("kodeFagomraade" to "AAP", "kodeKlassifik" to "AAPUAA", "verdi" to "skjult")),
                            forekomst(felt = "oppdrag_110_oppdrags_linje_150_datoVedtakTom", tags = mapOf("kodeFagomraade" to "AAP", "kodeKlassifik" to "AAPUAA", "verdi" to "skjult")),
                            forekomst(felt = "oppdrag_110_oppdrags_linje_150_sats", tags = mapOf("kodeFagomraade" to "AAP", "kodeKlassifik" to "AAPUAA", "verdi" to "skjult")),
                            forekomst(felt = "oppdrag_110_oppdrags_linje_150_fradragTillegg", tags = mapOf("kodeFagomraade" to "AAP", "kodeKlassifik" to "AAPUAA", "verdi" to "T")),
                            forekomst(felt = "oppdrag_110_oppdrags_linje_150_typeSats", tags = mapOf("kodeFagomraade" to "AAP", "kodeKlassifik" to "AAPUAA", "verdi" to "DAG")),
                            forekomst(felt = "oppdrag_110_oppdrags_linje_150_skyldnerId", tags = mapOf("kodeFagomraade" to "AAP", "kodeKlassifik" to "AAPUAA", "verdi" to "skjult")),
                            forekomst(felt = "oppdrag_110_oppdrags_linje_150_brukKjoreplan", tags = mapOf("kodeFagomraade" to "AAP", "kodeKlassifik" to "AAPUAA", "verdi" to "N")),
                            forekomst(felt = "oppdrag_110_oppdrags_linje_150_saksbehId", tags = mapOf("kodeFagomraade" to "AAP", "kodeKlassifik" to "AAPUAA", "verdi" to "skjult")),
                            forekomst(felt = "oppdrag_110_oppdrags_linje_150_utbetalesTilId", tags = mapOf("kodeFagomraade" to "AAP", "kodeKlassifik" to "AAPUAA", "verdi" to "skjult")),
                            forekomst(felt = "oppdrag_110_oppdrags_linje_150_henvisning", tags = mapOf("kodeFagomraade" to "AAP", "kodeKlassifik" to "AAPUAA", "verdi" to "skjult")),
                            forekomst(felt = "oppdrag_110_oppdrags_linje_150_refFagsystemId", tags = mapOf("kodeFagomraade" to "AAP", "kodeKlassifik" to "AAPUAA", "verdi" to "skjult")),
                            forekomst(felt = "oppdrag_110_oppdrags_linje_150_refDelytelseId", tags = mapOf("kodeFagomraade" to "AAP", "kodeKlassifik" to "AAPUAA", "verdi" to "skjult")),
                            forekomst(felt = "oppdrag_110_oppdrags_linje_150_vedtakssats_157_vedtakssats", tags = mapOf("kodeFagomraade" to "AAP", "kodeKlassifik" to "AAPUAA", "verdi" to "skjult")),
                            forekomst(felt = "oppdrag_110_oppdrags_linje_150_attestant_180_attestantId", tags = mapOf("kodeFagomraade" to "AAP", "kodeKlassifik" to "AAPUAA", "verdi" to "skjult")),
                        ),
                )

            metrikker shouldBe
                listOf(
                    forventetJsonMetrikk,
                    datometrikk("Innsending"),
                    datometrikk("Linje"),
                    datometrikk("Oppdrag"),
                    forventetXmlMetrikk,
                    datometrikk("Innsending"),
                    datometrikk("Linje"),
                    datometrikk("Oppdrag"),
                )
        }

        test("datoKlassifikFom på siste dag i kjeden gir Slutt for Innsending, men Start for Linje") {
            val oppdrag =
                oppdrag110(
                    linjer =
                        listOf(
                            linje(delytelseId = "A", fom = 1.januar, tom = 31.januar, datoKlassifikFom = 1.januar),
                            linje(delytelseId = "B", refDelytelseId = "A", fom = 31.januar, tom = 31.januar, datoKlassifikFom = 31.januar),
                        ),
                )

            // Innsendingen er gyldig, DatoKlassifikFomRegel slår ikke til
            FraXmlFormat.opprett(oppdrag)

            val forekomster =
                DatoMetrikker
                    .fra(listOf(oppdrag))
                    .flatMap { it.forekomster }
                    .map { it.tags }
                    .filter { it["datofelt"] == "datoKlassifikFom" }

            fun verdier(periodetype: String) = forekomster.filter { it["periodetype"] == periodetype }.map { it["verdi"] }

            // B erstatter A fra 31. januar, så kjedeperioden er 1.–31. januar og B starter på siste dag
            verdier("Innsending") shouldBe listOf("Start", "Slutt")
            // Målt mot linjens egen periode starter begge linjene på fom
            verdier("Linje") shouldBe listOf("Start", "Start")
        }
    })
