package libs.log

import ch.qos.logback.classic.Level
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.slf4j.MDC
import org.slf4j.MarkerFactory

class LogWrapperTest :
    FunSpec({
        test("åpen logger med unntak sender meldingen til openLog og unntaket til sensitiveLog") {
            loggingEventTest { openLogger(it).error("noe feilet", IllegalStateException("hemmelig")) }.apply {
                open?.formattedMessage shouldBe "noe feilet (se sensitiv logg for detaljer om IllegalStateException)"
                open?.throwableProxy.shouldBeNull()

                sensitive?.formattedMessage shouldBe "noe feilet"
                sensitive?.throwableProxy?.message shouldBe "hemmelig"

                audit.shouldBeNull()
                other.shouldBeNull()
            }
        }

        test("åpen logger uten unntak logger bare til openLog") {
            loggingEventTest { openLogger(it).info("hei {}", "verden") }.apply {
                open?.formattedMessage shouldBe "hei verden"
                open?.loggerName shouldBe "test"
                open?.level shouldBe Level.INFO
                sensitive.shouldBeNull()
                audit.shouldBeNull()
                other.shouldBeNull()
            }
        }

        test("åpen logger tolker unntak som siste argument som cause") {
            loggingEventTest { openLogger(it).warn("feil i {}", "steg", IllegalStateException("hemmelig")) }.apply {
                open?.formattedMessage shouldBe "feil i steg (se sensitiv logg for detaljer om IllegalStateException)"
                open?.throwableProxy.shouldBeNull()

                sensitive?.formattedMessage shouldBe "feil i steg"
                sensitive?.throwableProxy?.message shouldBe "hemmelig"
            }
        }

        test("åpen logger maskerer unntak som argument og logger detaljene sensitivt") {
            loggingEventTest { openLogger(it).info("{} i {}", IllegalStateException("hemmelig"), "steg") }.apply {
                open?.formattedMessage shouldBe "<IllegalStateException> i steg (se sensitiv logg for detaljer)"
                open?.throwableProxy.shouldBeNull()

                sensitive?.formattedMessage shouldBe "java.lang.IllegalStateException: hemmelig i steg"
                sensitive?.throwableProxy.shouldBeNull()
            }
        }

        test("åpen logger maskerer unntak i key-value-par og logger detaljene sensitivt") {
            val unntak = IllegalStateException("hemmelig")
            loggingEventTest {
                openLogger(it)
                    .atInfo()
                    .addKeyValue("feil", unntak)
                    .addKeyValue("steg", "beregning")
                    .log("noe skjedde")
            }.apply {
                open?.formattedMessage shouldBe "noe skjedde (se sensitiv logg for detaljer)"
                open?.keyValuePairs?.map { it.key to it.value } shouldBe
                    listOf("feil" to "<IllegalStateException>", "steg" to "beregning")

                sensitive?.formattedMessage shouldBe "noe skjedde"
                sensitive?.keyValuePairs?.map { it.key to it.value } shouldBe listOf("feil" to unntak, "steg" to "beregning")
            }
        }

        test("åpen logger med fluent API og setCause sender unntaket til sensitiveLog") {
            loggingEventTest {
                openLogger(it).atError().setCause(IllegalStateException("hemmelig")).log("noe feilet")
            }.apply {
                open?.formattedMessage shouldBe "noe feilet (se sensitiv logg for detaljer om IllegalStateException)"
                open?.throwableProxy.shouldBeNull()

                sensitive?.formattedMessage shouldBe "noe feilet"
                sensitive?.throwableProxy?.message shouldBe "hemmelig"
            }
        }

        test("åpen logger fjerner MDC-felter som ikke er tillatt, men sensitiv logg får alle") {
            try {
                MDC.put("trace_id", "trace")
                MDC.put("saksnummer", "123")
                MDC.put("fnr", "12345678910")

                loggingEventTest {
                    openLogger(it, allowedMdcFields = setOf("saksnummer")).error("feil", IllegalStateException())
                }.apply {
                    open?.mdcPropertyMap shouldBe mapOf("trace_id" to "trace", "saksnummer" to "123")
                    sensitive?.mdcPropertyMap shouldBe mapOf("trace_id" to "trace", "saksnummer" to "123", "fnr" to "12345678910")
                }

                MDC.get("fnr") shouldBe "12345678910"
            } finally {
                MDC.clear()
            }
        }

        test("åpen logger med SENSITIVE_LOG-markør logger bare til sensitiveLog") {
            loggingEventTest { openLogger(it).info(MarkerFactory.getMarker("SENSITIVE_LOG"), "fnr 12345678910") }.apply {
                sensitive?.formattedMessage shouldBe "fnr 12345678910"
                open.shouldBeNull()
                audit.shouldBeNull()
                other.shouldBeNull()
            }
        }

        test("sensitiv logger med OPEN_LOG-markør logger bare til sensitiveLog") {
            loggingEventTest { sensitiveLogger(it).info(MarkerFactory.getMarker("OPEN_LOG"), "fnr 12345678910") }.apply {
                sensitive?.formattedMessage shouldBe "fnr 12345678910"
                open.shouldBeNull()
                audit.shouldBeNull()
                other.shouldBeNull()
            }
        }

        test("åpen logger erstatter manglende melding") {
            loggingEventTest { openLogger(it).info(null) }.apply {
                open?.formattedMessage shouldBe "<ingen melding>"
            }
        }

        test("åpen logger logger ikke under rotnivået") {
            loggingEventTest { openLogger(it).debug("detaljer") } shouldBe LogEvents(null, null, null, null)
        }

        test("sensitiv logger logger bare til sensitiveLog og beholder unntaket") {
            loggingEventTest { sensitiveLogger(it).error("feil for {}", "12345678910", IllegalStateException("hemmelig")) }.apply {
                sensitive?.formattedMessage shouldBe "feil for 12345678910"
                sensitive?.throwableProxy?.message shouldBe "hemmelig"
                open.shouldBeNull()
                audit.shouldBeNull()
                other.shouldBeNull()
            }
        }
    })
