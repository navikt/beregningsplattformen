package libs.log

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldNotContain
import org.slf4j.MDC

class OtherLogTest :
    FunSpec({
        test("logging uten wrapper går til otherLog") {
            loggingEventTest { it.info("fra tredjepart") }.apply {
                other?.formattedMessage shouldBe "fra tredjepart"
                open.shouldBeNull()
                sensitive.shouldBeNull()
                audit.shouldBeNull()
            }
        }

        test("otherLog skriver unntak uten stack trace og bare tillatte MDC-felter") {
            try {
                MDC.put("trace_id", "trace")
                MDC.put("span_id", "span")
                MDC.put("trace_flags", "01")
                MDC.put("fnr", "12345678910")

                val json = otherLogJsonTest { it.error("fra tredjepart", IllegalStateException("hemmelig")) }

                json["message"] shouldBe "fra tredjepart"
                json["trace_id"] shouldBe "trace"
                json["span_id"] shouldBe "span"
                json["trace_flags"] shouldBe "01"
                json.keys shouldNotContain "fnr"
                json.keys shouldNotContain "stack_trace"
                json.toString() shouldNotContain "hemmelig"
            } finally {
                MDC.clear()
            }
        }
    })
