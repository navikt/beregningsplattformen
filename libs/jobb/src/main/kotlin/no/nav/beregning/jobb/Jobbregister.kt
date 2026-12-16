package no.nav.beregning.jobb

/**
 * Register over jobbtyper konsumenten har aktivert. Motor: `Jobbtype`.
 */
class Jobbregister(
    typer: List<Jobbtype>,
) {
    private val byType: Map<String, Jobbtype> = typer.associateBy { it.type }

    fun parse(type: String): Jobbtype = byType[type] ?: error("Ukjent jobbtype: $type. Registrer den i Jobbregister.")

    fun cronTyper(): List<Jobbtype> = byType.values.filter { it.cron != null }

    fun alle(): Collection<Jobbtype> = byType.values
}
