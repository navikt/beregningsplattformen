package ci

import ci.App.Companion.apper
import org.gradle.api.DefaultTask
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.provider.MapProperty
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.TaskAction
import org.gradle.api.tasks.options.Option

abstract class PåvirkedeModulerTask : DefaultTask() {
    @get:Input
    abstract val modulKataloger: MapProperty<String, String>

    @get:Input
    abstract val direkteAvhengigheter: MapProperty<String, Set<String>>

    @get:Internal
    abstract val prosjektRot: DirectoryProperty

    @get:Internal
    @set:Option(option = "siden", description = "Git-referansen endringene regnes fra. Standard er origin/main.")
    var siden: String? = null

    @get:Internal
    @set:Option(option = "alle-apper", description = "Ta med alle apper, også de som ikke er påvirket. Brukes for å redeploye alt.")
    var alleApper: Boolean = false

    @TaskAction
    fun kjør() {
        val prosjektRotFil = prosjektRot.get().asFile
        val modulkataloger = modulKataloger.get()

        val allePåvirkedeModuler = PåvirkedeModuler(
            prosjektRot = prosjektRotFil,
            modulKataloger = modulkataloger,
            direkteAvhengigheter = direkteAvhengigheter.get(),
            logger = logger
        ).finn(siden = siden?.let { GitReferanse(it.trim()) } ?: GitReferanse.OriginMain)

        val utgangspunktForApper = when (alleApper) {
            true -> modulkataloger.keys
            false -> allePåvirkedeModuler
        }

        val apper = utgangspunktForApper.apper(
            rot = prosjektRotFil.toPath(),
            modulKataloger = modulkataloger
        )
        val resten = allePåvirkedeModuler - apper.map { it.modul }.toSet()
        require(allePåvirkedeModuler.map { it.artefaktnavn() }.distinct().size == allePåvirkedeModuler.size) {
            "Flere påvirkede moduler har samme artefaktnavn"
        }

        println(
            jsonObjekt(
                "apper" to apper.somJsonArray { it.somJson() },
                "resten" to resten.somJsonArray(),
                "testmoduler" to resten.somJsonArray { it.somTestmodul(modulkataloger) },
                "alle" to allePåvirkedeModuler.somJsonArray()
            )
        )
    }
}
