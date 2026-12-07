package no.nav.utbetaling.beregning.beregningsplattform.database

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

import com.zaxxer.hikari.HikariDataSource
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.ktor.client.request.get
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ServerReady
import io.ktor.server.testing.testApplication
import libs.jdbc.isHealthy
import org.testcontainers.DockerClientFactory

import no.nav.utbetaling.beregning.beregningsplattform.config.ApplicationState
import no.nav.utbetaling.beregning.beregningsplattform.config.applicationLifecycleConfig
import no.nav.utbetaling.beregning.beregningsplattform.config.installNaisRoutes
import no.nav.utbetaling.beregning.beregningsplattform.initializeDatabase

class DatabaseReadinessTest :
    FunSpec({
        val postgres = PostgresListener()
        extensions(postgres)

        test("readiness feiler når PostgreSQL blir utilgjengelig, mens liveness består") {
            val applicationState = ApplicationState()
            lateinit var dataSource: HikariDataSource

            testApplication {
                application {
                    dataSource = initializeDatabase(postgres.properties)
                    applicationLifecycleConfig(applicationState)
                    installNaisRoutes(applicationState, readynessCheck = {
                        withContext(Dispatchers.IO) { dataSource.isHealthy() }
                    })
                }
                startApplication()

                dataSource.isClosed shouldBe false
                client.get("/internal/isReady").status shouldBe HttpStatusCode.InternalServerError
                // Testmotoren sender ikke ServerReady.
                application.monitor.raise(ServerReady, application.environment)
                client.get("/internal/isReady").status shouldBe HttpStatusCode.OK

                val dockerClient = DockerClientFactory.instance().client()
                var containerPaused = false
                try {
                    dockerClient.pauseContainerCmd(postgres.container.containerId).exec()
                    containerPaused = true
                    client.get("/internal/isReady").status shouldBe HttpStatusCode.InternalServerError
                    client.get("/internal/isAlive").status shouldBe HttpStatusCode.OK
                } finally {
                    if (containerPaused) {
                        dockerClient.unpauseContainerCmd(postgres.container.containerId).exec()
                    }
                }

                client.get("/internal/isReady").status shouldBe HttpStatusCode.OK
            }
        }
    })
