package libs.beregning

import java.time.LocalDate
import java.time.LocalDateTime

import com.fasterxml.jackson.module.kotlin.readValue
import libs.beregning.EkstraInfo
import libs.beregning.aktoer.AktoerId
import libs.beregning.dataklasser.BeregningsStatus
import libs.beregning.fordeler.FordelingInput
import libs.beregning.oppdrag.Oppdrag
import libs.beregning.oppdrag.OppdragConverter.toOppdrag
import libs.beregning.oppdrag.OppdragConverter.toOppdragslinjer
import libs.beregning.oppdrag.OppdragId
import libs.beregning.oppdrag.YtelseKlasseKode
import libs.beregning.oppdrag.YtelseKlasseKodeRef
import libs.beregning.oppdrag25.Oppdrag110
import libs.beregning.util.xmlMapper

object TestUtil {
    val klassekodeLookup: Map<YtelseKlasseKodeRef, YtelseKlasseKode>
        get() = KlassekodeTestdata.klassekodeLookup

    fun oppdragFraFil(fileName: String): Oppdrag =
        xmlMapper.readValue<Oppdrag110>(readFile(fileName)).let { oppdrag110 ->
            val oppdragId = OppdragId(0)
            val aktoerIdByOffNr = mutableMapOf(oppdrag110.oppdragGjelderId to AktoerId(1))

            fun aktoerIdFor(offNr: String): AktoerId = aktoerIdByOffNr.getOrPut(offNr) { AktoerId(aktoerIdByOffNr.size + 1L) }

            val linjer =
                oppdrag110
                    .toOppdragslinjer(klassekodeLookup)
                    .zip(oppdrag110.oppdragsLinje150)
                    .map { (oppdragslinje, xmlLinje) ->
                        oppdragslinje.copy(
                            utbetalesTilId = xmlLinje.utbetalesTilId?.let(::aktoerIdFor),
                            skyldnerId = xmlLinje.skyldnerId?.let(::aktoerIdFor),
                        )
                    }

            oppdrag110.toOppdrag(AktoerId(1), oppdragId).medOppdragslinjer(linjer)
        }

    fun readFile(fileName: String): String {
        val stream =
            this::class.java.classLoader.getResourceAsStream(fileName)
                ?: throw IllegalStateException("File '$fileName' could not be read")
        return stream.bufferedReader().use { it.readText() }
    }
}

fun testFordelingInput(
    konto: String = "",
    gjelder: AktoerId = AktoerId(1),
    beregnet: LocalDateTime = LocalDateTime.now(),
    utbetalesTil: AktoerId? = null,
    status: BeregningsStatus = BeregningsStatus.BEREGNET,
    ekstraInfo: MutableList<EkstraInfo> = mutableListOf(),
    overfoeringsdato: LocalDate? = LocalDate.of(2025, 4, 1),
) = FordelingInput(konto, gjelder, beregnet, utbetalesTil, status, ekstraInfo, overfoeringsdato)
