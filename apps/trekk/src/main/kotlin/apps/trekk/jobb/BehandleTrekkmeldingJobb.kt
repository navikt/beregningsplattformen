package apps.trekk.jobb

import java.sql.SQLException

import kotlinx.serialization.SerializationException

import apps.trekk.TrekkService
import apps.trekk.dto.TrekkDTO
import libs.kotlinx.KotlinxJson
import org.jdbi.v3.core.JdbiException

import no.nav.beregning.jobb.Jobb
import no.nav.beregning.jobb.Jobbtype

internal class BehandleTrekkmeldingJobb(
    private val trekkService: TrekkService,
) : Jobbtype {
    override val type = TYPE
    override val navn = "Behandle trekkmelding"
    override val beskrivelse = "Oppretter eller oppdaterer trekkvedtak fra ett lagret trekkbevis. Jobben kjøres som en asynkron jobb i bakgrunnen etter at trekkmeldingen er lagret."
    override val retries = MAKS_FORSØK

    override fun konstruer() =
        Jobb { input, transaksjon ->
            val bevisId = input.payload.toLongOrNull()?.takeIf { it > 0 } ?: throw TrekkJobbFeil("UGYLDIG_BEVIS_ID")
            try {
                val trekkJson = trekkService.hentTrekkbevismelding(bevisId, transaksjon) ?: throw TrekkJobbFeil("BEVIS_MANGLER")
                val trekk = KotlinxJson.decodeFromString<TrekkDTO>(trekkJson).trekk ?: throw TrekkJobbFeil("TREKK_MANGLER")
                trekkService.lagEllerOppdaterTrekkvedtak(trekk, bevisId, transaksjon)
            } catch (feil: Exception) {
                // Jobbmotoren lagrer feilmeldingen og registrerer feilmeldingen i historikk.
                throw when (feil) {
                    is TrekkJobbFeil -> feil
                    is SerializationException -> TrekkJobbFeil("UGYLDIG_JSON")
                    is IllegalArgumentException -> TrekkJobbFeil("UGYLDIGE_TREKKDATA")
                    is JdbiException, is SQLException -> TrekkJobbFeil(databasefeilkode(feil))
                    else -> TrekkJobbFeil("UVENTET_FEIL")
                }
            }
        }

    companion object {
        const val TYPE = "behandle-trekkmelding"
        const val MAKS_FORSØK = 3
    }
}

private fun databasefeilkode(feil: Exception): String {
    val sqlFeil = generateSequence<Throwable>(feil) { it.cause }.filterIsInstance<SQLException>().firstOrNull()
    return if (sqlFeil?.sqlState?.startsWith("22") == true) "UGYLDIGE_TREKKDATA" else "DATABASEFEIL"
}

private class TrekkJobbFeil(
    kode: String,
) : RuntimeException(kode)
