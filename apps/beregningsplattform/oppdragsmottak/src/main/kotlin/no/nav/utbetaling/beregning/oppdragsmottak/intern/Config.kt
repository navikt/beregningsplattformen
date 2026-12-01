package no.nav.utbetaling.beregning.oppdragsmottak.intern

internal fun Map<String, String>.configFor(key: String): String = requireNotNull(this[key] ?: System.getenv(key)) { "Mangler config for $key" }
