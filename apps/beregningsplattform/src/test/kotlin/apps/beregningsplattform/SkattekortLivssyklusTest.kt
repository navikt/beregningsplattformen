package apps.beregningsplattform

import com.zaxxer.hikari.HikariDataSource
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.ktor.server.application.ApplicationStopped
import io.ktor.server.config.MapApplicationConfig
import io.ktor.server.testing.testApplication

internal class SkattekortLivssyklusTest :
    FunSpec({
        test("Ktor starter utsending etter moduloppsett og stopper den før databasepoolen lukkes") {
            val hendelser = mutableListOf<String>()
            HikariDataSource().use { dataSource ->
                testApplication {
                    environment { config = MapApplicationConfig() }
                    application {
                        monitor.subscribe(ApplicationStopped) {
                            dataSource.close()
                            hendelser.add("database lukket")
                        }
                        registrerDevLivssyklus(
                            start = { hendelser.add("utsending startet") },
                            stopp = {
                                dataSource.isClosed shouldBe false
                                hendelser.add("utsending stoppet")
                            },
                        )
                        hendelser.add("moduloppsett ferdig")
                    }
                    startApplication()

                    hendelser shouldBe listOf("moduloppsett ferdig", "utsending startet")
                }

                hendelser shouldBe listOf("moduloppsett ferdig", "utsending startet", "utsending stoppet", "database lukket")
                dataSource.isClosed shouldBe true
            }
        }
    })
