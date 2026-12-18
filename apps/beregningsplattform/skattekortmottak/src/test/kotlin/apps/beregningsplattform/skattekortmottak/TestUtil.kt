package apps.beregningsplattform.skattekortmottak

import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf

internal object TestUtil {
    const val SYNTETISK_PERSONIDENT = "27819697588"

    fun String.readFromResource(): String =
        checkNotNull(TestUtil::class.java.classLoader.getResource(this)) {
            "Fant ikke testressursen '$this'"
        }.readText()

    fun skattekortMockEngine(
        body: String,
        status: HttpStatusCode = HttpStatusCode.Accepted,
    ): MockEngine =
        MockEngine {
            respond(
                content = body,
                status = status,
                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
            )
        }
}
