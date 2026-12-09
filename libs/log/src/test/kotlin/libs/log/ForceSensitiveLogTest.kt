package libs.log

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

class ForceSensitiveLogTest :
    FunSpec({
        test("logger koblet til forceSensitiveLog logger bare til sensitive log") {
            forceSensitiveLogTest { it.info("select * from person where fnr = '12345678910'") }
                ?.formattedMessage shouldBe "select * from person where fnr = '12345678910'"
        }

        test("forceSensitiveLog overstyrer også openLog") {
            forceSensitiveLogTest { openLogger(it).info("åpen melding") }?.formattedMessage shouldBe "åpen melding"
        }
    })
