package libs.database

import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.sql.DataSource

import com.zaxxer.hikari.HikariDataSource
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeSameInstanceAs
import org.jdbi.v3.core.kotlin.mapTo
import org.testcontainers.containers.PostgreSQLContainer

class TransactionProviderTest :
    FunSpec({
        val postgres = PostgreSQLContainer<Nothing>("postgres:17-alpine")

        beforeSpec {
            postgres.start()
        }
        afterSpec {
            postgres.stop()
        }

        test("nestede transaksjoner bruker samme handle") {
            postgres.medDatabase { _, transactions ->
                transactions.transaction {
                    val ytreHandle = this
                    transactions.transaction {
                        this shouldBeSameInstanceAs ytreHandle
                        isInTransaction shouldBe true
                    }
                    isInTransaction shouldBe true
                }
            }
        }

        test("to komponenter deler transaksjon og committer først når den ytre blokken er ferdig") {
            postgres.medDatabase { dataSource, transactions ->
                val foerste = TestKomponent(transactions, "foerste")
                val andre = TestKomponent(transactions, "andre")

                transactions.transaction {
                    foerste.lagre(1)
                    andre.lagre(2)
                    foerste.antall() shouldBe 1
                    andre.antall() shouldBe 1
                    dataSource.antall("foerste") shouldBe 0
                    dataSource.antall("andre") shouldBe 0
                }

                dataSource.antall("foerste") shouldBe 1
                dataSource.antall("andre") shouldBe 1
                dataSource.hikariPoolMXBean.activeConnections shouldBe 0
            }
        }

        test("feil etter nestede komponentkall ruller tilbake begge komponentenes endringer") {
            postgres.medDatabase { dataSource, transactions ->
                val foerste = TestKomponent(transactions, "foerste")
                val andre = TestKomponent(transactions, "andre")
                val forventetFeil = IllegalStateException("Feil etter begge komponentene")

                shouldThrow<IllegalStateException> {
                    transactions.transaction {
                        foerste.lagre(1)
                        andre.lagre(2)
                        throw forventetFeil
                    }
                } shouldBeSameInstanceAs forventetFeil

                dataSource.antall("foerste") shouldBe 0
                dataSource.antall("andre") shouldBe 0
                dataSource.hikariPoolMXBean.activeConnections shouldBe 0

                foerste.lagre(3)
                dataSource.antall("foerste") shouldBe 1
            }
        }

        test("feil i en nestet komponent ruller tilbake endringer fra den første komponenten") {
            postgres.medDatabase { dataSource, transactions ->
                val foerste = TestKomponent(transactions, "foerste")
                val forventetFeil = IllegalArgumentException("Feil i andre komponent")

                shouldThrow<IllegalArgumentException> {
                    transactions.transaction {
                        foerste.lagre(1)
                        transactions.transaction {
                            execute("INSERT INTO andre VALUES (2)")
                            throw forventetFeil
                        }
                    }
                } shouldBeSameInstanceAs forventetFeil

                dataSource.antall("foerste") shouldBe 0
                dataSource.antall("andre") shouldBe 0
                dataSource.hikariPoolMXBean.activeConnections shouldBe 0
            }
        }

        test("parallelle transaksjoner på ulike tråder deler ikke handle eller endringer") {
            postgres.medDatabase { dataSource, transactions ->
                val beggeStartet = CountDownLatch(2)
                val beggeLest = CountDownLatch(2)
                val foerste = TestKomponent(transactions, "foerste")
                Executors.newFixedThreadPool(2).use { executor ->
                    val resultater =
                        listOf(1, 2).map { id ->
                            executor.submit<Int> {
                                transactions.transaction {
                                    foerste.lagre(id)
                                    beggeStartet.countDown()
                                    check(beggeStartet.await(5, TimeUnit.SECONDS)) { "Begge transaksjonene startet ikke" }
                                    foerste.antall() shouldBe 1
                                    val synligId = createQuery("SELECT id FROM foerste").mapTo(Int::class.java).one()
                                    beggeLest.countDown()
                                    check(beggeLest.await(5, TimeUnit.SECONDS)) { "Begge transaksjonene leste ikke før commit" }
                                    synligId
                                }
                            }
                        }

                    resultater.map { it.get(10, TimeUnit.SECONDS) } shouldBe listOf(1, 2)
                }
                dataSource.antall("foerste") shouldBe 2
                dataSource.hikariPoolMXBean.activeConnections shouldBe 0
            }
        }

        test("Kotlin-mapping er konfigurert for alle komponenter") {
            postgres.medDatabase { _, transactions ->
                transactions.transaction {
                    createQuery("SELECT 42 AS id, 'test' AS navn").mapTo<TestRad>().one() shouldBe TestRad(42, "test")
                }
            }
        }
    })

private data class TestRad(
    val id: Int,
    val navn: String,
)

private class TestKomponent(
    private val transactions: TransactionProvider,
    private val tabell: String,
) {
    fun lagre(id: Int) =
        transactions.transaction {
            createUpdate("INSERT INTO $tabell VALUES (:id)").bind("id", id).execute()
        }

    fun antall(): Int =
        transactions.transaction {
            createQuery("SELECT count(*) FROM $tabell").mapTo(Int::class.java).one()
        }
}

private fun DataSource.antall(tabell: String): Int =
    connection.use { connection ->
        connection.createStatement().use { statement ->
            statement.executeQuery("SELECT count(*) FROM $tabell").use { resultat ->
                check(resultat.next())
                resultat.getInt(1)
            }
        }
    }

private fun PostgreSQLContainer<*>.medDatabase(block: (HikariDataSource, TransactionProvider) -> Unit) {
    Database.initialize(newDatabaseConfig()).use { dataSource ->
        dataSource.connection.use { connection ->
            connection.createStatement().use { statement ->
                statement.execute("CREATE TABLE foerste (id INT PRIMARY KEY)")
                statement.execute("CREATE TABLE andre (id INT PRIMARY KEY)")
            }
        }
        block(dataSource, TransactionProvider(dataSource))
    }
}
