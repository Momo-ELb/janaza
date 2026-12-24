package be.janaza.app.domain

/** Numéros belges au format international, groupés pour être lus et dictés facilement. */
object PhoneNumbers {
    private const val BELGIUM = "+32"
    private const val LANDLINE_DIGITS = 8
    private const val MOBILE_DIGITS = 9
    private val ONE_DIGIT_AREAS = setOf('2', '3', '4', '9')

    fun format(number: String): String {
        val digits = number.removePrefix(BELGIUM)
        return when {
            !number.startsWith(BELGIUM) -> number
            digits.length == MOBILE_DIGITS -> "$BELGIUM ${group(digits, 3, 2, 2, 2)}"
            digits.length == LANDLINE_DIGITS && digits.first() in ONE_DIGIT_AREAS ->
                "$BELGIUM ${group(digits, 1, 3, 2, 2)}"
            digits.length == LANDLINE_DIGITS -> "$BELGIUM ${group(digits, 2, 2, 2, 2)}"
            else -> number
        }
    }

    private fun group(
        digits: String,
        vararg sizes: Int,
    ): String {
        var start = 0
        return sizes.joinToString(" ") { size -> digits.substring(start, start + size).also { start += size } }
    }
}
