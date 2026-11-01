package be.mazipro.janaza.announcement.lifecycle

import org.springframework.stereotype.Component
import java.security.SecureRandom

/** Draws the short id of a new announcement, the path of its public page (ADR 0005, point 2). */
fun interface ShortIdGenerator {
    fun next(): String
}

/**
 * [LENGTH] base62 characters from a [SecureRandom], about 59.5 bits: unrelated to the id of the announcement, and too many
 * to guess the page of an announcement one does not know.
 */
@Component
class SecureShortIdGenerator : ShortIdGenerator {
    private val random = SecureRandom()

    override fun next(): String = String(CharArray(LENGTH) { ALPHABET[random.nextInt(ALPHABET.length)] })

    companion object {
        const val ALPHABET = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz"
        const val LENGTH = 10
    }
}
