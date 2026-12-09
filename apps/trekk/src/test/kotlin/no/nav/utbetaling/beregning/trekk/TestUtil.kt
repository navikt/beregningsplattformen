package no.nav.utbetaling.beregning.trekk

object TestUtil {
    fun String.readFromResource(): String =
        checkNotNull(TestUtil::class.java.classLoader.getResource(this)) {
            "Fant ikke testressursen '$this'"
        }.readText()
}
