package libs.log

import kotlin.reflect.KClass

import libs.log.intern.AapenLogwrapper
import libs.log.intern.SensitivLogwrapper
import org.slf4j.Logger
import org.slf4j.LoggerFactory

/**
 * API for å bruke i alle klasser som ønsker å logge.
 * Bruke `aapen.` eller `sensitiv.` og bruk slf4j-API'et som normalt.
 * Logger-navnet kan bli rart i companion-objekter, så der kan det være
 * å definere sin egen logger ved å bruke API'et under.
 */
inline val <reified T : Any> T.aapen: Logger get() = aapenLogger(T::class)
inline val <reified T : Any> T.sensitiv: Logger get() = sensitivLogger(T::class)

/**
 * API for å lage en logger-instans som kan brukes til å sende som parameter
 * videre til tredjeparts rammeverk, eller om man ønsker å definere sin egen logger.
 */
fun aapenLogger(
    klasse: KClass<*>,
    tillatteMdcFelter: Set<String> = emptySet(),
) = when {
    tillatteMdcFelter.isEmpty() -> aapneLoggere.get(klasse.java)
    else -> AapenLogwrapper(LoggerFactory.getLogger(klasse.java), tillatteMdcFelter)
}

fun sensitivLogger(klasse: KClass<*>): Logger = sensitiveLoggere.get(klasse.java)

fun aapenLogger(
    navn: String,
    tillatteMdcFelter: Set<String> = emptySet(),
): Logger = aapenLogger(LoggerFactory.getLogger(navn), tillatteMdcFelter)

fun aapenLogger(
    logger: Logger,
    tillatteMdcFelter: Set<String> = emptySet(),
): Logger = AapenLogwrapper(logger, tillatteMdcFelter.toSet())

fun sensitivLogger(navn: String): Logger = sensitivLogger(LoggerFactory.getLogger(navn))

fun sensitivLogger(logger: Logger): Logger = SensitivLogwrapper(logger)

/**
 * Unngår å lage en ny wrapper-instans for hvert kall hvor det er mulig
 */
private val aapneLoggere =
    object : ClassValue<Logger>() {
        override fun computeValue(type: Class<*>): Logger = AapenLogwrapper(LoggerFactory.getLogger(type), emptySet())
    }

private val sensitiveLoggere =
    object : ClassValue<Logger>() {
        override fun computeValue(type: Class<*>): Logger = SensitivLogwrapper(LoggerFactory.getLogger(type))
    }
