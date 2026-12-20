package libs.domene.identifikator

/**
 * Rollene gjenspeiler hva vi forventer at fagsystemene sender inn til
 * oppdragstidslinjen. Reglene gjelder ikke nødvendigvis for beregning generelt.
 */
sealed interface Gjelder

sealed interface UtbetalesTil

sealed interface RefunderesTil

@JvmInline
value class Personidentifikator(
    val identifikator: String,
) : Gjelder,
    UtbetalesTil

@JvmInline
value class Organisasjonsnummer(
    val nummer: String,
) : UtbetalesTil,
    RefunderesTil
