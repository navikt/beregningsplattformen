package apps.lab.backend.api

import java.util.Collections
import java.util.IdentityHashMap

import libs.oppdrag.UgyldigInnsendingException

internal object Feilmelding {
    fun fra(throwable: Throwable): String {
        val linjer = mutableListOf<String>()
        val besøkte = Collections.newSetFromMap(IdentityHashMap<Throwable, Boolean>())

        var gjeldende: Throwable? = throwable
        while (gjeldende != null && besøkte.add(gjeldende)) {
            gjeldende.message?.takeIf { it.isNotBlank() }?.let { melding ->
                linjer.add("\t".repeat(linjer.size) + melding)
                if (gjeldende is UgyldigInnsendingException) return linjer.joinToString("\n")
            }
            gjeldende = gjeldende.cause
        }

        return linjer.joinToString("\n")
    }
}
