package ci

import java.nio.file.Path
import kotlin.io.path.exists
import kotlin.io.path.invariantSeparatorsPathString
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.nameWithoutExtension

internal fun String.artefaktnavn(): String {
    require(matches(Regex(":(apps|libs)(:[a-z0-9-]+)+|:build-logic"))) { "Ugyldig modulnavn" }
    return removePrefix(":apps:").removePrefix(":").replace(':', '-')
}

internal data class Miljø(
    val cluster: String,
    val naiseratorPath: String
)

internal data class App (
    val modul: String,
    val katalog: String,
    val navn: String,
    val testmiljøer: List<Miljø>,
    val prodmiljøer: List<Miljø>,
) {
    companion object {

        fun Set<String>.apper(rot: Path, modulKataloger: Map<String, String>) = filter { it.startsWith(":apps") }
            .mapNotNull { modul ->
                val modulKatalog = rot.resolve(modulKataloger.getValue(modul))
                val miljøer = miljøer(rot, modulKatalog)
                if (miljøer.isEmpty()) return@mapNotNull null
                val (prodmiljøer, testmiljøer) = miljøer.partition { it.cluster.startsWith("prod") }
                App(
                    modul = modul,
                    katalog = modulKatalog.relativTil(rot),
                    navn = modul.artefaktnavn(),
                    testmiljøer = testmiljøer,
                    prodmiljøer = prodmiljøer,
                )
            }

        fun Set<String>.app(rot: Path, modulKataloger: Map<String, String>, navn: String, miljø: String): App? {
            val apper = apper(rot, modulKataloger)
            val app = apper.singleOrNull { it.navn == navn }
                ?: apper.singleOrNull { it.navn.contains(navn) }
                ?: return null // Ikke unikt nok navn/ fant ikke app

            val valgt = (app.testmiljøer + app.prodmiljøer).velg(miljø) ?: return null
            return app.copy(
                testmiljøer = app.testmiljøer.filter { it == valgt },
                prodmiljøer = app.prodmiljøer.filter { it == valgt },
            )
        }

        private val Miljø.filnavn get() = naiseratorPath.substringAfterLast('/').substringBeforeLast('.')
        private fun List<Miljø>.velg(miljø: String) =
            singleOrNull { it.filnavn == miljø } ?: singleOrNull { it.cluster == miljø || it.filnavn.contains(miljø) }

        private val naiserator = Regex("naiserator-(dev|prod)(?:-q[0-9]+)?")

        private fun miljøer(rot: Path, modulKatalog: Path): List<Miljø> {
            val naisKatalog = modulKatalog.resolve(".nais")
            if (!naisKatalog.exists()) return emptyList()
            return naisKatalog.listDirectoryEntries("*.yaml")
                .mapNotNull { naiseratorPath ->
                    val treff = naiserator.matchEntire(naiseratorPath.nameWithoutExtension) ?: return@mapNotNull null
                    Miljø(
                        cluster = "${treff.groupValues[1]}-gcp",
                        naiseratorPath = naiseratorPath.relativTil(rot),
                    )
                }
                .sortedWith(compareBy({ it.cluster }, { it.naiseratorPath }))
        }

        private fun Path.relativTil(rot: Path) = rot.relativize(this).invariantSeparatorsPathString
    }
}
