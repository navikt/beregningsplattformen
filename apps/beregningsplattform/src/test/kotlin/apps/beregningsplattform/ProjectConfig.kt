package apps.beregningsplattform

import apps.beregningsplattform.config.PropertiesConfig
import io.kotest.core.config.AbstractProjectConfig
import io.ktor.server.config.ApplicationConfig

class ProjectConfig : AbstractProjectConfig() {
    override suspend fun beforeProject() {
        PropertiesConfig.load(ApplicationConfig("application-test.conf"))
    }
}
