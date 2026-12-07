package libs.beregning.integrasjon

import java.io.File

import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.SerializationFeature
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule
import com.fasterxml.jackson.module.kotlin.readValue
import com.fasterxml.jackson.module.kotlin.registerKotlinModule
import libs.beregning.fordeler.SkatteKontekst

object SkatteKontekstFileRepository {
    // Test-Norge bruker maaned + 80 for syntetiske personidenter.
    private val syntetiskPersonident = Regex("[0-9]{2}(8[1-9]|9[0-2])[0-9]{7}")

    private val json: ObjectMapper =
        ObjectMapper()
            .registerModule(JavaTimeModule())
            .registerKotlinModule()
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)
            .configure(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS, false)
            .enable(SerializationFeature.INDENT_OUTPUT)

    fun lagre(
        skatteKontekst: SkatteKontekst,
        dir: File,
        filnavn: String,
    ) {
        dir.mkdirs()
        File(dir, filnavn).writeText(json.writeValueAsString(skatteKontekst))
    }

    fun les(fil: File): SkatteKontekst {
        println("Leser fil ${fil.absolutePath}")
        val skatteKontekst = json.readValue<SkatteKontekst>(fil.readText())
        skatteKontekst.skattekort?.let { skattekort ->
            require(skattekort.personident.matches(syntetiskPersonident)) {
                "Skattekort i ${fil.path} krever syntetisk personident (maaned + 80)"
            }
            val oppdragFil = File(fil.absoluteFile.parentFile, "oppdrag.json")
            require(OppdragFileRepository.les(oppdragFil).all { it.oppdragGjelderId == skattekort.personident }) {
                "Skattekort i ${fil.path} og oppdrag i ${oppdragFil.path} gjelder ikke samme person"
            }
        }
        return skatteKontekst
    }

    fun les(
        dir: File,
        filnavn: String,
    ): SkatteKontekst = les(File(dir, filnavn))
}
