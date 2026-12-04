package no.nav.utbetaling.beregning.skattekort.intern

import javax.sql.DataSource

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.mockk.Runs
import io.mockk.clearMocks
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.just
import io.mockk.mockk
import libs.kotlinx.KotlinxJson

import no.nav.utbetaling.beregning.skattekort.TestUtil.readFromResource

// TODO: Aktiver importene sammen med databaseoppsettet når lagring er på plass.
// import com.zaxxer.hikari.HikariDataSource
// import io.kotest.matchers.shouldBe
// import libs.jdbc.Jdbc
// import libs.jdbc.JdbcConfig
// import libs.jdbc.migrate
// import org.testcontainers.containers.PostgreSQLContainer

internal class SkattekortServiceTest :
    FunSpec({
        val dataSource = mockk<DataSource>()
        val skattekortKlient = mockk<SkattekortKlient>()
        val skattekortService = SkattekortService(dataSource, skattekortKlient)

        // TODO: Når servicen lagrer, erstatt dataSource og service over med dette oppsettet.
        // val postgres = PostgreSQLContainer<Nothing>("postgres:17-alpine")
        // var dataSource: HikariDataSource? = null
        // lateinit var transactionProvider: TransactionProvider
        // lateinit var service: SkattekortService
        //
        // beforeSpec {
        //     postgres.start()
        //     val database =
        //         Jdbc.initialize(
        //             JdbcConfig(postgres.jdbcUrl, postgres.username, postgres.password),
        //         )
        //     dataSource = database
        //     database.migrate(schema = "skattekort") {
        //         locations("classpath:db/migration/skattekort")
        //     }
        //     transactionProvider = TransactionProvider(database)
        //     skattekortService = SkattekortService(database, skattekortKlient)
        // }
        //
        // afterSpec {
        //     try {
        //         dataSource?.close()
        //     } finally {
        //         postgres.stop()
        //     }
        // }
        //
        // beforeEach {
        //     transactionProvider.transaction {
        //         execute("TRUNCATE TABLE skattekort.forskuddstrekk, skattekort.skattekort RESTART IDENTITY")
        //     }
        // }

        beforeEach {
            clearMocks(skattekortKlient)
        }

        test("gyldig bestilling sendes til skattekortklienten én gang") {
            val bestilling = KotlinxJson.decodeFromString<SkattekortBestillingRequest>("bestill-skattekort.json".readFromResource())
            coEvery { skattekortKlient.bestillSkattekort(any()) } just Runs

            skattekortService.bestillSkattekort(bestilling)

            coVerify(exactly = 1) { skattekortKlient.bestillSkattekort(bestilling) }
        }

        test("ugyldig personident eller år avvises før skattekortklienten kalles") {
            val bestilling = KotlinxJson.decodeFromString<SkattekortBestillingRequest>("bestill-skattekort.json".readFromResource())

            listOf(
                bestilling.copy(personIdent = ""),
                bestilling.copy(aar = 1899),
            ).forEach { ugyldigBestilling ->
                shouldThrow<IllegalArgumentException> {
                    skattekortService.bestillSkattekort(ugyldigBestilling)
                }
            }

            coVerify(exactly = 0) { skattekortKlient.bestillSkattekort(any()) }
        }

        test("mottak av skattekort prosesserer lagring av skattekort") {
            val respons = KotlinxJson.decodeFromString<SkattekortBestillingResponse>("motta-skattekort-bestilling.json".readFromResource())

            skattekortService.behandleSkattekortBestilling(respons)

            coVerify(exactly = 0) { skattekortKlient.bestillSkattekort(any()) }

            // TODO: Aktiver sammen med databaseoppsettet. Eksemplet viser manuell lagring og uthenting.
            // Når servicen lagrer selv, fjern lagre-kallet her og verifiser raden som servicen har lagret.
            // transactionProvider.transaction {
            //     val id = SkattekortRepository.lagre(this, respons.fnr, respons.inntektsaar, respons.kilde)
            //     val lagredeSkattekort = SkattekortRepository.finnSkattekort(this, respons.fnr)
            //     lagredeSkattekort shouldBe listOf(SkattekortRad(id, respons.fnr, respons.inntektsaar, respons.kilde))
            // }
        }
    })
