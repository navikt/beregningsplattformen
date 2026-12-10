package libs.log

import kotlin.reflect.KClass

import libs.log.intern.OpenLogWrapper
import libs.log.intern.SensitiveLogWrapper
import org.slf4j.Logger
import org.slf4j.LoggerFactory

/**
 * API for å bruke i alle klasser som ønsker å logge.
 * Bruke `open.` eller `sensitive.` og bruk slf4j-API'et som normalt.
 * Logger-navnet kan bli rart i companion-objekter, så der kan det være
 * å definere sin egen logger ved å bruke API'et under.
 */
inline val <reified T : Any> T.open: Logger get() = openLogger(T::class)
inline val <reified T : Any> T.sensitive: Logger get() = sensitiveLogger(T::class)

/**
 * API for å lage en logger-instans som kan brukes til å sende som parameter
 * videre til tredjeparts rammeverk, eller om man ønsker å definere sin egen logger.
 */
fun openLogger(
    klass: KClass<*>,
    allowedMdcFields: Set<String> = emptySet(),
) = when {
    allowedMdcFields.isEmpty() -> openLoggers.get(klass.java)
    else -> OpenLogWrapper(LoggerFactory.getLogger(klass.java), allowedMdcFields)
}

fun sensitiveLogger(klass: KClass<*>): Logger = sensitiveLoggers.get(klass.java)

fun openLogger(
    name: String,
    allowedMdcFields: Set<String> = emptySet(),
): Logger = openLogger(LoggerFactory.getLogger(name), allowedMdcFields)

fun openLogger(
    logger: Logger,
    allowedMdcFields: Set<String> = emptySet(),
): Logger = OpenLogWrapper(logger, allowedMdcFields.toSet())

fun sensitiveLogger(name: String): Logger = sensitiveLogger(LoggerFactory.getLogger(name))

fun sensitiveLogger(logger: Logger): Logger = SensitiveLogWrapper(logger)

/**
 * Unngår å lage en ny wrapper-instans for hvert kall hvor det er mulig
 */
private val openLoggers =
    object : ClassValue<Logger>() {
        override fun computeValue(type: Class<*>): Logger = OpenLogWrapper(LoggerFactory.getLogger(type), emptySet())
    }

private val sensitiveLoggers =
    object : ClassValue<Logger>() {
        override fun computeValue(type: Class<*>): Logger = SensitiveLogWrapper(LoggerFactory.getLogger(type))
    }
