package libs.log

import org.slf4j.Logger
import org.slf4j.LoggerFactory
import org.slf4j.MDC

private fun logger(name: String): Logger = LoggerFactory.getLogger(name)

val secureLog: Logger = logger("secureLog")
val appLog: Logger = logger("appLog")
val authLog: Logger = logger("auth")
val httpLog: Logger = logger("http")

object Log {
    fun debug(
        message: String,
        logger: Logger = appLog,
    ) {
        logger.debug(message)
    }

    fun debug(
        message: String,
        secretMsg: String,
        logger: Logger = appLog,
    ) {
        logger.debug(message)
        secureLog.debug("$message | $secretMsg")
    }

    fun info(
        message: String,
        logger: Logger = appLog,
    ) {
        logger.info(message)
    }

    fun error(
        message: String,
        logger: Logger = appLog,
    ) {
        logger.error(message)
    }

    fun error(
        message: String,
        error: Throwable,
        logger: Logger = appLog,
    ) {
        MDC.putCloseable("location", location(error)).use {
            logger.error(message)
            secureLog.error(message, error)
        }
    }

    fun error(
        message: String,
        secretMsg: String,
        error: Throwable,
        logger: Logger = appLog,
    ) {
        MDC.putCloseable("location", location(error)).use {
            logger.error(message)
            secureLog.error("$message | $secretMsg", error)
        }
    }

    private fun location(e: Throwable): String =
        e.stackTrace
            .dropWhile { it.fileName == "ApiError.kt" }
            .firstOrNull { it.fileName != null }
            ?.let { "${it.fileName}:${it.lineNumber}" }
            ?: "unknown"
}
