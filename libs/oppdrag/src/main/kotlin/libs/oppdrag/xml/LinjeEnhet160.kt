package libs.oppdrag.xml

import java.time.LocalDate

internal data class LinjeEnhet160(
    val typeEnhet: String,
    val enhet: String? = null,
    val datoEnhetFom: LocalDate,
)
