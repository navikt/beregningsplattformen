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

        test("clustere som starter med prod blir prodmiljøer, de andre testmiljøer, underkataloger ignoreres") {
            fil("apps/beregningsplattform/.nais/app_prod-gcp.yaml")
            fil("apps/beregningsplattform/.nais/app_prod-fss.yaml")
            fil("apps/beregningsplattform/.nais/app_dev-gcp.yaml")
            fil("apps/beregningsplattform/.nais/test/app_test-gcp.yaml")
            fil("apps/beregningsplattform/.nais/app_dev-fss.json")

            setOf(":apps:beregningsplattform").apper(rot, kataloger) shouldBe
                listOf(
                    App(
                        ":apps:beregningsplattform",
                        "apps/beregningsplattform",
                        "beregningsplattform",
                        testmiljøer = listOf(Miljø("dev-gcp", "apps/beregningsplattform/.nais/app_dev-gcp.yaml")),
                        prodmiljøer =
                            listOf(
                                Miljø("prod-fss", "apps/beregningsplattform/.nais/app_prod-fss.yaml"),
                                Miljø("prod-gcp", "apps/beregningsplattform/.nais/app_prod-gcp.yaml"),
                            ),
                    ),
                )
        }

        test("bare filer med nøyaktig én _ og ikke-blanke deler er naiserator-filer") {
            fil("apps/beregningsplattform/.nais/q1_dev-fss.yaml")
            fil("apps/beregningsplattform/.nais/q2_dev-fss.yaml")
            fil("apps/beregningsplattform/.nais/naiserator-dev.yaml")
            fil("apps/beregningsplattform/.nais/a_b_dev-gcp.yaml")
            fil("apps/beregningsplattform/.nais/_dev-gcp.yaml")
            fil("apps/beregningsplattform/.nais/app_.yaml")
            fil("apps/beregningsplattform/.nais/ _dev-gcp.yaml")

            setOf(":apps:beregningsplattform").apper(rot, kataloger).single().testmiljøer shouldBe
                listOf(
                    Miljø("dev-fss", "apps/beregningsplattform/.nais/q1_dev-fss.yaml"),
                    Miljø("dev-fss", "apps/beregningsplattform/.nais/q2_dev-fss.yaml"),
                )
        }

        test("navn er modulstien uten :apps: med bindestrek, katalog er relativ til roten") {
            fil("apps/lab/backend/.nais/lab-backend_dev-gcp.yaml")

            setOf(":apps:lab:backend").apper(rot, mapOf(":apps:lab:backend" to "apps/lab/backend")) shouldBe
                listOf(
                    App(
                        ":apps:lab:backend",
                        "apps/lab/backend",
                        "lab-backend",
                        testmiljøer = listOf(Miljø("dev-gcp", "apps/lab/backend/.nais/lab-backend_dev-gcp.yaml")),
                        prodmiljøer = emptyList(),
                    ),
                )
        }

        test("app uten naiserator-filer i .nais gir ingenting") {
            fil("apps/backend/build.gradle.kts")
            fil("apps/backend/.nais/Dockerfile")
            fil("apps/backend/.nais/alerts.yaml")

            setOf(":apps:backend").apper(rot, kataloger).shouldBeEmpty()
        }

        test("moduler utenfor :apps tas ikke med") {
            fil("libs/beregning/.nais/app_dev-gcp.yaml")

            setOf(":libs:beregning").apper(rot, kataloger).shouldBeEmpty()
        }

        context("app") {
            val moduler = setOf(":apps:backend", ":apps:beregningsplattform", ":apps:lab:backend")
            val alleKataloger = kataloger + (":apps:lab:backend" to "apps/lab/backend")

            fun naisFiler() {
                fil("apps/beregningsplattform/.nais/q1_dev-fss.yaml")
                fil("apps/beregningsplattform/.nais/q2_dev-fss.yaml")
                fil("apps/beregningsplattform/.nais/app_prod-fss.yaml")
                fil("apps/backend/.nais/app_dev-gcp.yaml")
                fil("apps/lab/backend/.nais/app_dev-gcp.yaml")
            }

            test("gir appen med bare testmiljøet som matcher") {
                naisFiler()
                moduler.app(rot, alleKataloger, navn = "beregningsplattform", miljø = "q1") shouldBe
                    App(
                        ":apps:beregningsplattform",
                        "apps/beregningsplattform",
                        "beregningsplattform",
                        testmiljøer = listOf(Miljø("dev-fss", "apps/beregningsplattform/.nais/q1_dev-fss.yaml")),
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
                        prodmiljøer = listOf(Miljø("prod-fss", "apps/beregningsplattform/.nais/app_prod-fss.yaml")),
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
                        testmiljøer = listOf(Miljø("dev-gcp", "apps/backend/.nais/app_dev-gcp.yaml")),
                        prodmiljøer = emptyList(),
                    )
            }

            test("null når miljøet ikke finnes") {
                naisFiler()
                moduler.app(rot, alleKataloger, navn = "beregningsplattform", miljø = "dev-gcp").shouldBeNull()
            }

            test("null når miljøet matcher flere testmiljøer") {
                naisFiler()
                moduler.app(rot, alleKataloger, navn = "beregningsplattform", miljø = "dev-fss").shouldBeNull()
            }

            test("eksakt filnavn velges selv om det også er en del av et annet filnavn") {
                naisFiler()
                fil("apps/beregningsplattform/.nais/q1_dev-fss-2.yaml")

                moduler.app(rot, alleKataloger, navn = "beregningsplattform", miljø = "q1_dev-fss")?.testmiljøer shouldBe
                    listOf(Miljø("dev-fss", "apps/beregningsplattform/.nais/q1_dev-fss.yaml"))
            }

            test("null når miljøet matcher både et testmiljø og et prodmiljø") {
                naisFiler()
                fil("apps/beregningsplattform/.nais/q1_prod-fss.yaml")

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
