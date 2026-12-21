package ci

import groovy.json.JsonSlurper
import io.kotest.core.spec.style.FunSpec
import io.kotest.engine.spec.tempdir
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.gradle.testkit.runner.GradleRunner
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption.APPEND
import java.nio.file.StandardOpenOption.CREATE
import kotlin.io.path.createParentDirectories
import kotlin.io.path.writeText

class PåvirkedeModulerPluginTest :
    FunSpec({
        fun Path.fil(sti: String, innhold: String = "") {
            resolve(sti).createParentDirectories().writeText(innhold)
        }

        fun Path.git(vararg argumenter: String) {
            val prosess =
                ProcessBuilder("git", *argumenter)
                    .directory(toFile())
                    .redirectErrorStream(true)
                    .start()
            val ut = prosess.inputStream.bufferedReader().use { it.readText() }
            check(prosess.waitFor() == 0) { ut }
        }

        fun Path.lagreEndringer() {
            git("add", ".")
            git("-c", "user.name=Test", "-c", "user.email=test@example.invalid", "commit", "--no-gpg-sign", "-m", "Test")
        }

        fun prosjekt(): Path {
            val rot = tempdir().toPath()
            rot.fil(
                "settings.gradle.kts",
                """
                rootProject.name = "test"
                include(":libs:grunnlag", ":libs:beregning", ":libs:annet", ":apps:trekk")
                """.trimIndent(),
            )
            rot.fil("build.gradle.kts", """plugins { id("paavirkede-moduler") }""")
            rot.fil("libs/grunnlag/build.gradle.kts", "plugins { `java-library` }")
            rot.fil(
                "libs/beregning/build.gradle.kts",
                """
                plugins { java }
                dependencies { implementation(project(":libs:grunnlag")) }
                """.trimIndent(),
            )
            rot.fil("libs/annet/build.gradle.kts", "plugins { java }")
            rot.fil(
                "apps/trekk/build.gradle.kts",
                """
                plugins { application }
                dependencies { implementation(project(":libs:beregning")) }
                """.trimIndent(),
            )
            rot.fil("apps/trekk/.nais/naiserator-dev.yaml")
            rot.fil("apps/trekk/.nais/naiserator-prod.yaml")
            return rot
        }

        fun Path.gradle(vararg argumenter: String) =
            GradleRunner
                .create()
                .withProjectDir(toFile())
                .withPluginClasspath()
                .withArguments("--offline", "-q", *argumenter)

        fun Path.påvirkedeModulerSiden(siden: String): Any {
            val resultat = gradle("paavirkedeModuler", "--siden=$siden").build()
            return JsonSlurper().parseText(resultat.output.trim().lines().last())
        }

        fun Path.påvirkedeModuler(endretFil: String? = null): Any {
            git("init")
            lagreEndringer()
            if (endretFil != null) {
                val fil = resolve(endretFil).createParentDirectories()
                Files.writeString(fil, "\n", CREATE, APPEND)
                lagreEndringer()
            }
            return påvirkedeModulerSiden(if (endretFil == null) "HEAD" else "HEAD~1")
        }

        val testmiljø = mapOf("cluster" to "dev-gcp", "naiseratorPath" to "apps/trekk/.nais/naiserator-dev.yaml")
        val prodmiljø = mapOf("cluster" to "prod-gcp", "naiseratorPath" to "apps/trekk/.nais/naiserator-prod.yaml")
        val trekk =
            mapOf(
                "modul" to ":apps:trekk",
                "katalog" to "apps/trekk",
                "navn" to "trekk",
                "testmiljoer" to listOf(testmiljø),
                "prodmiljoer" to listOf(prodmiljø),
            )

        val annet = mapOf("modul" to ":libs:annet", "katalog" to "libs/annet", "navn" to "libs-annet")
        val beregning = mapOf("modul" to ":libs:beregning", "katalog" to "libs/beregning", "navn" to "libs-beregning")
        val grunnlag = mapOf("modul" to ":libs:grunnlag", "katalog" to "libs/grunnlag", "navn" to "libs-grunnlag")
        val bygglogikk = mapOf("modul" to ":build-logic", "katalog" to "build-logic", "navn" to "build-logic")
        val ingenModuler = listOf("apper", "resten", "testmoduler", "alle").associateWith { emptyList<String>() }

        test("endring i en app påvirker ikke bibliotekene den bruker") {
            prosjekt().påvirkedeModuler("apps/trekk/src/main/java/Trekk.java") shouldBe
                mapOf(
                    "apper" to listOf(trekk),
                    "resten" to emptyList<String>(),
                    "testmoduler" to emptyList<Any>(),
                    "alle" to listOf(":apps:trekk"),
                )
        }

        test("endring bare i en workflow påvirker ingen moduler") {
            prosjekt().påvirkedeModuler(".github/workflows/gradle-test-pull-request.yaml") shouldBe ingenModuler
        }

        test("endringer i Markdown og dokumentasjon påvirker ingen moduler") {
            val rot = prosjekt()
            rot.git("init")
            rot.lagreEndringer()
            rot.fil("README.md")
            rot.fil("apps/trekk/README.md")
            rot.fil("libs/grunnlag/README.md")
            rot.fil("build-logic/README.md")
            rot.fil("dokumentasjon/figur.svg")
            rot.lagreEndringer()

            rot.påvirkedeModulerSiden("HEAD~1") shouldBe ingenModuler
        }

        test("kodeendringer teller selv om samme commit endrer dokumentasjon i en annen modul") {
            val rot = prosjekt()
            rot.git("init")
            rot.lagreEndringer()
            rot.fil("libs/annet/src/main/java/Annet.java", "class Annet {}")
            rot.fil("apps/trekk/README.md")
            rot.lagreEndringer()

            rot.påvirkedeModulerSiden("HEAD~1") shouldBe
                mapOf(
                    "apper" to emptyList<String>(),
                    "resten" to listOf(":libs:annet"),
                    "testmoduler" to listOf(annet),
                    "alle" to listOf(":libs:annet"),
                )
        }

        test("sammenligning av HEAD med seg selv gir ingen påvirkede moduler") {
            prosjekt().påvirkedeModuler() shouldBe ingenModuler
        }

        test("endring i et bibliotek tar med direkte og indirekte avhengige, men ikke andre moduler") {
            prosjekt().påvirkedeModuler("libs/grunnlag/src/main/java/Grunnlag.java") shouldBe
                mapOf(
                    "apper" to listOf(trekk),
                    "resten" to listOf(":libs:beregning", ":libs:grunnlag"),
                    "testmoduler" to listOf(beregning, grunnlag),
                    "alle" to listOf(":apps:trekk", ":libs:beregning", ":libs:grunnlag"),
                )
        }

        test("flytting mellom biblioteker påvirker begge og appen som bruker kildebiblioteket") {
            val rot = prosjekt()
            val kilde = "libs/beregning/src/main/java/Sats.java"
            val mål = "libs/annet/src/main/java/Sats.java"
            rot.git("init")
            rot.git("config", "diff.renames", "true")
            rot.fil(kilde, "class Sats {}")
            rot.lagreEndringer()
            Files.move(rot.resolve(kilde), rot.resolve(mål).createParentDirectories())
            rot.lagreEndringer()

            rot.påvirkedeModulerSiden("HEAD~1") shouldBe
                mapOf(
                    "apper" to listOf(trekk),
                    "resten" to listOf(":libs:annet", ":libs:beregning"),
                    "testmoduler" to listOf(annet, beregning),
                    "alle" to listOf(":apps:trekk", ":libs:annet", ":libs:beregning"),
                )
        }

        listOf("gradle.properties", "settings.gradle.kts").forEach { fil ->
            test("endring i $fil påvirker alle moduler unntatt build-logic") {
                prosjekt().påvirkedeModuler(fil) shouldBe
                    mapOf(
                        "apper" to listOf(trekk),
                        "resten" to listOf(":libs:annet", ":libs:beregning", ":libs:grunnlag"),
                        "testmoduler" to listOf(annet, beregning, grunnlag),
                        "alle" to listOf(":apps:trekk", ":libs:annet", ":libs:beregning", ":libs:grunnlag"),
                    )
            }
        }

        val alleMedBygglogikk =
            mapOf(
                "apper" to listOf(trekk),
                "resten" to listOf(":build-logic", ":libs:annet", ":libs:beregning", ":libs:grunnlag"),
                "testmoduler" to listOf(bygglogikk, annet, beregning, grunnlag),
                "alle" to listOf(":apps:trekk", ":build-logic", ":libs:annet", ":libs:beregning", ":libs:grunnlag"),
            )

        test("ukjent Git-referanse påvirker alle moduler og build-logic") {
            val rot = prosjekt()
            rot.git("init")
            rot.lagreEndringer()

            rot.påvirkedeModulerSiden("HEAD~1") shouldBe alleMedBygglogikk
        }

        listOf(
            "build-logic/build.gradle.kts",
            "build-logic/settings.gradle.kts",
            "build-logic/src/main/kotlin/kotlin-conventions.gradle.kts",
        ).forEach { fil ->
            test("endring i $fil påvirker alle moduler og build-logic") {
                prosjekt().påvirkedeModuler(fil) shouldBe alleMedBygglogikk
            }
        }

        test("endring i CI-logikken påvirker bare build-logic") {
            prosjekt().påvirkedeModuler("build-logic/src/main/kotlin/ci/App.kt") shouldBe
                mapOf(
                    "apper" to emptyList<Any>(),
                    "resten" to listOf(":build-logic"),
                    "testmoduler" to listOf(bygglogikk),
                    "alle" to listOf(":build-logic"),
                )
        }

        test("appDeployConfig returnerer bare det valgte miljøet") {
            val resultat = prosjekt().gradle("appDeployConfig", "--app=trekk", "--miljo=dev").build()
            JsonSlurper().parseText(resultat.output.trim().lines().last()) shouldBe
                (trekk + ("prodmiljoer" to emptyList<Map<String, String>>()))
        }

        test("appDeployConfig avviser miljønavn som treffer både test og prod") {
            val resultat = prosjekt().gradle("appDeployConfig", "--app=trekk", "--miljo=naiserator").buildAndFail()
            resultat.output shouldContain "Fant ingen unik app og ett unikt miljø"
        }
    })
