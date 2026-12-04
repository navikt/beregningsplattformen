package libs.beregningsflyt

import java.nio.file.Files
import java.nio.file.Path

import kotlin.io.path.exists
import kotlin.io.path.invariantSeparatorsPathString
import kotlin.io.path.name
import kotlin.io.path.readText
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

import libs.beregning.fordeler.SkatteKontekst

/**
 * Leser scenarioer fra [ROT], der hvert scenario er en katalog med kontekst.json, oppdrag.json osv.
 * Stien er relativ til modulkatalogen, som er arbeidskatalogen når testene kjøres.
 */
internal object Scenariolaster {
    private val ROT: Path = Path.of("src/test/resources/scenario")

    // Test-Norge bruker maaned + 80 for syntetiske personidenter.
    private val syntetiskPersonident = Regex("[0-9]{2}(8[1-9]|9[0-2])[0-9]{7}")

    fun lastAlle(): List<Scenario> = finnScenarioNavn().sorted().map(::last)

    fun last(navn: String): Scenario {
        val katalog = ROT.resolve(navn)
        val relaterteBeregningerPath = katalog.resolve("relaterteBeregninger.json")
        val relaterteBeregninger =
            if (relaterteBeregningerPath.exists()) {
                relaterteBeregningerPath.readText()
            } else {
                null
            }

        val scenario =
            Scenario(
                navn = navn,
                kontekst = scenarioJson.decodeFromString(Kontekst.serializer(), katalog.resolve("kontekst.json").readText()),
                oppdrag = katalog.resolve("oppdrag.json").readText(),
                skatteKontekst = katalog.resolve("skatteKontekst.json").readText(),
                trekk = katalog.resolve("trekk.json").readText(),
                relaterteBeregninger = relaterteBeregninger,
                resultat = katalog.resolve("resultat.json").readText(),
            )
        val skatteKontekst = scenarioJson.decodeFromString<SkatteKontekst>(scenario.skatteKontekst)
        skatteKontekst.skattekort?.let { skattekort ->
            require(skattekort.personident.matches(syntetiskPersonident)) {
                "Skattekort i ${katalog.resolve("skatteKontekst.json")} krever syntetisk personident (maaned + 80)"
            }
            require(
                scenarioJson.parseToJsonElement(scenario.oppdrag).jsonArray.all {
                    it.jsonObject["oppdragGjelderId"]?.jsonPrimitive?.content == skattekort.personident
                },
            ) {
                "Skattekort og oppdrag i $katalog gjelder ikke samme person"
            }
        }
        return scenario
    }

    private fun finnScenarioNavn(): List<String> =
        Files.walk(ROT).use { stier ->
            stier
                .filter { it.name == "kontekst.json" }
                .map { ROT.relativize(it.parent).invariantSeparatorsPathString }
                .toList()
        }

    private val scenarioJson: Json =
        Json {
            ignoreUnknownKeys = true
            isLenient = true
        }
}
