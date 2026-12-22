package apps.lab.backend.config

import java.net.URI

import kotlinx.serialization.Serializable

import com.typesafe.config.ConfigFactory
import io.ktor.server.config.ApplicationConfig
import io.ktor.server.config.HoconApplicationConfig
import io.ktor.server.config.getAs
import io.ktor.server.config.withFallback
import libs.authentication.TokenValidationConfig

private const val APPLICATION_CONF = "application"
private const val AZUREAD_CONF = "azureAd"

internal object PropertiesConfig {
    lateinit var config: ApplicationConfig
        private set

    fun load(applicationConfig: ApplicationConfig) {
        if (!::config.isInitialized) {
            config = applicationConfig
        }
    }

    val applicationProperties by lazy {
        config.property(APPLICATION_CONF).getAs<ApplicationProperties>()
    }

    val azureAdProperties by lazy {
        config.property(AZUREAD_CONF).getAs<AzureAdProperties>()
    }

    @Serializable
    data class ApplicationProperties(
        val profile: Profile,
    )

    @Serializable
    data class AzureAdProperties(
        val clientId: String,
        val issuer: String,
        val jwksUri: String,
    ) {
        internal fun toTokenValidationConfig(): TokenValidationConfig =
            TokenValidationConfig(
                audience = clientId,
                issuer = issuer,
                jwksUrl = URI(jwksUri).toURL(),
            )
    }
}

internal fun ApplicationConfig.loadEnv(): ApplicationConfig {
    val hoconConfig = HoconApplicationConfig(ConfigFactory.load())
    val environmentName = System.getenv("NAIS_CLUSTER_NAME") ?: System.getProperty("NAIS_CLUSTER_NAME")
    val environment = environmentName?.lowercase()?.substringBefore("-") ?: "local"
    val environmentConfig = ApplicationConfig("application-$environment.conf")
    return environmentConfig overriding this overriding hoconConfig
}

private infix fun ApplicationConfig.overriding(other: ApplicationConfig): ApplicationConfig = this.withFallback(other)

internal enum class Profile {
    LOCAL,
    TEST,
    DEV,
}
