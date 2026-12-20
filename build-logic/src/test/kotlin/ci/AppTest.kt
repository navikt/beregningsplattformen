package ci

import ci.App.Companion.app
import ci.App.Companion.apper
import io.kotest.core.spec.style.FunSpec
import io.kotest.engine.spec.tempdir
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import java.nio.file.Path
import kotlin.io.path.createParentDirectories
import kotlin.io.path.writeText

class AppTest :
    FunSpec({
        lateinit var rot: Path

        beforeTest { rot = tempdir().toPath() }

        fun fil(sti: String) = rot.resolve(sti).createParentDirectories().writeText("")

        val kataloger =
            mapOf(
                ":apps:backend" to "apps/backend",
                ":apps:beregningsplattform" to "apps/beregningsplattform",
                ":libs:beregning" to "libs/beregning",
            )

        test("dev og prod får riktig cluster, underkataloger og andre filtyper ignoreres") {
            fil("apps/beregningsplattform/.nais/naiserator-prod.yaml")
            fil("apps/beregningsplattform/.nais/naiserator-dev.yaml")
            fil("apps/beregningsplattform/.nais/test/naiserator-dev-q1.yaml")
            fil("apps/beregningsplattform/.nais/naiserator-dev-q2.json")

            setOf(":apps:beregningsplattform").apper(rot, kataloger) shouldBe
                listOf(
                    App(
                        ":apps:beregningsplattform",
                        "apps/beregningsplattform",
                        "beregningsplattform",
                        testmiljøer = listOf(Miljø("dev-gcp", "apps/beregningsplattform/.nais/naiserator-dev.yaml")),
                        prodmiljøer = listOf(Miljø("prod-gcp", "apps/beregningsplattform/.nais/naiserator-prod.yaml")),
                    ),
                )
        }

        test("flere q-miljøer kan bruke samme cluster") {
            fil("apps/beregningsplattform/.nais/naiserator-dev-q1.yaml")
            fil("apps/beregningsplattform/.nais/naiserator-dev-q2.yaml")

            setOf(":apps:beregningsplattform").apper(rot, kataloger).single().testmiljøer shouldBe
                listOf(
                    Miljø("dev-gcp", "apps/beregningsplattform/.nais/naiserator-dev-q1.yaml"),
                    Miljø("dev-gcp", "apps/beregningsplattform/.nais/naiserator-dev-q2.yaml"),
                )
        }

        test("navn er modulstien uten :apps: med bindestrek, katalog er relativ til roten") {
            fil("apps/lab/backend/.nais/naiserator-dev.yaml")

            setOf(":apps:lab:backend").apper(rot, mapOf(":apps:lab:backend" to "apps/lab/backend")) shouldBe
                listOf(
                    App(
                        ":apps:lab:backend",
                        "apps/lab/backend",
                        "lab-backend",
                        testmiljøer = listOf(Miljø("dev-gcp", "apps/lab/backend/.nais/naiserator-dev.yaml")),
                        prodmiljøer = emptyList(),
                    ),
                )
        }

        test("app uten naiserator-filer i .nais gir ingenting") {
            fil("apps/backend/build.gradle.kts")
            fil("apps/backend/.nais/Dockerfile")
            fil("apps/backend/.nais/alerts.yaml")
            fil("apps/backend/.nais/naiserator_prod-gcp.yaml")
            fil("apps/backend/.nais/naiserator-test.yaml")
            fil("apps/backend/.nais/naiserator-dev-q.yaml")
            fil("apps/backend/.nais/naiserator-prod-backup.yaml")

            setOf(":apps:backend").apper(rot, kataloger).shouldBeEmpty()
        }

        test("moduler utenfor :apps tas ikke med") {
            fil("libs/beregning/.nais/naiserator-dev.yaml")

            setOf(":libs:beregning").apper(rot, kataloger).shouldBeEmpty()
        }

        context("app") {
            val moduler = setOf(":apps:backend", ":apps:beregningsplattform", ":apps:lab:backend")
            val alleKataloger = kataloger + (":apps:lab:backend" to "apps/lab/backend")

            fun naisFiler() {
                fil("apps/beregningsplattform/.nais/naiserator-dev-q1.yaml")
                fil("apps/beregningsplattform/.nais/naiserator-dev-q2.yaml")
                fil("apps/beregningsplattform/.nais/naiserator-prod.yaml")
                fil("apps/backend/.nais/naiserator-dev.yaml")
                fil("apps/lab/backend/.nais/naiserator-dev.yaml")
            }

            test("gir appen med bare testmiljøet som matcher") {
                naisFiler()
                moduler.app(rot, alleKataloger, navn = "beregningsplattform", miljø = "q1") shouldBe
                    App(
                        ":apps:beregningsplattform",
                        "apps/beregningsplattform",
                        "beregningsplattform",
                        testmiljøer = listOf(Miljø("dev-gcp", "apps/beregningsplattform/.nais/naiserator-dev-q1.yaml")),
                        prodmiljøer = emptyList(),
                    )
            }

            test("gir appen med bare prodmiljøet som matcher") {
                naisFiler()
                moduler.app(rot, alleKataloger, navn = "beregningsplattform", miljø = "prod") shouldBe
                    App(
                        ":apps:beregningsplattform",
                        "apps/beregningsplattform",
                        "beregningsplattform",
                        testmiljøer = emptyList(),
                        prodmiljøer = listOf(Miljø("prod-gcp", "apps/beregningsplattform/.nais/naiserator-prod.yaml")),
                    )
            }

            test("null når appen ikke finnes") {
                naisFiler()
                moduler.app(rot, alleKataloger, navn = "finnes-ikke", miljø = "dev").shouldBeNull()
            }

            test("null når navnet matcher flere apper") {
                naisFiler()
                moduler.app(rot, alleKataloger, navn = "ackend", miljø = "dev").shouldBeNull()
            }

            test("eksakt navn velges selv om det også er en del av et annet navn") {
                naisFiler()
                moduler.app(rot, alleKataloger, navn = "backend", miljø = "dev") shouldBe
                    App(
                        ":apps:backend",
                        "apps/backend",
                        "backend",
                        testmiljøer = listOf(Miljø("dev-gcp", "apps/backend/.nais/naiserator-dev.yaml")),
                        prodmiljøer = emptyList(),
                    )
            }

            test("null når miljøet ikke finnes") {
                naisFiler()
                moduler.app(rot, alleKataloger, navn = "beregningsplattform", miljø = "q3").shouldBeNull()
            }

            test("clusternavn velger et unikt miljø ved manuell deploy") {
                naisFiler()
                moduler.app(rot, alleKataloger, navn = "backend", miljø = "dev-gcp")?.testmiljøer shouldBe
                    listOf(Miljø("dev-gcp", "apps/backend/.nais/naiserator-dev.yaml"))
                moduler.app(rot, alleKataloger, navn = "beregningsplattform", miljø = "prod-gcp")?.prodmiljøer shouldBe
                    listOf(Miljø("prod-gcp", "apps/beregningsplattform/.nais/naiserator-prod.yaml"))
            }

            test("null når miljøet matcher flere testmiljøer") {
                naisFiler()
                moduler.app(rot, alleKataloger, navn = "beregningsplattform", miljø = "dev-gcp").shouldBeNull()
            }

            test("eksakt filnavn velges selv om det også er en del av et annet filnavn") {
                naisFiler()
                fil("apps/beregningsplattform/.nais/naiserator-dev-q10.yaml")

                moduler.app(rot, alleKataloger, navn = "beregningsplattform", miljø = "naiserator-dev-q1")?.testmiljøer shouldBe
                    listOf(Miljø("dev-gcp", "apps/beregningsplattform/.nais/naiserator-dev-q1.yaml"))
            }

            test("null når miljøet matcher både et testmiljø og et prodmiljø") {
                naisFiler()
                fil("apps/beregningsplattform/.nais/naiserator-prod-q1.yaml")

                moduler.app(rot, alleKataloger, navn = "beregningsplattform", miljø = "q1").shouldBeNull()
            }
        }

        test("somJson escaper anførselstegn og backslash, og gir tomme lister") {
            App("a", "b", "c", listOf(Miljø("dev-gcp", "sti/med\"fnutt\\x")), listOf(Miljø("prod-gcp", "p.yaml"))).somJson() shouldBe
                """{"modul":"a","katalog":"b","navn":"c","testmiljoer":[{"cluster":"dev-gcp","naiseratorPath":"sti/med\"fnutt\\x"}],""" +
                """"prodmiljoer":[{"cluster":"prod-gcp","naiseratorPath":"p.yaml"}]}"""
            App("a", "b", "c", emptyList(), emptyList()).somJson() shouldBe
                """{"modul":"a","katalog":"b","navn":"c","testmiljoer":[],"prodmiljoer":[]}"""
        }
    })
