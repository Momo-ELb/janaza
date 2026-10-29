package be.mazipro.janaza.content

// Phone numbers and e-mail addresses in a free text (rule `personal-data`, M2-11 spec, section 4; N7). Port of the
// detection of StageKamp's extraction/Contacts.kt (ADR 0001): the same e-mail pattern, masked forms included, and the
// same digit chains, decided group by group, so that a date ("Ordonnance du 29/11/2018") or an hour is not a number.
// StageKamp replaces what it finds; validateContent only needs to know that something is there.

/** A space inside a line. */
private const val SP = """[ \t  ]"""

/** An e-mail address, also masked: `(at)`, `[at]`, « arobase », `(dot)`, `[point]`, `@` and `.` between spaces. */
private val EMAIL =
    run {
        val at = """(?:$SP*@$SP*|$SP*[(\[]$SP*(?:at|arobase)$SP*[)\]]$SP*|$SP+arobase$SP+)"""
        val dot = """(?:\.|$SP+\.$SP+|$SP*[(\[]$SP*(?:dot|point)$SP*[)\]]$SP*)"""
        Regex("""[\p{L}\p{N}._%+-]+$at[\p{L}\p{N}-]+(?:$dot[\p{L}\p{N}-]+)*$dot\p{L}{2,}""", RegexOption.IGNORE_CASE)
    }

private val URL = Regex("""https?://[^\s)\]>]+""")

/**
 * Digit groups that follow each other: separated by a dot, a slash, a dash or spaces, possibly around them, by a line
 * break, or by brackets. Whether they hold a phone number, a date or something else is decided group by group.
 */
private val DIGIT_CHAIN =
    run {
        val join = """(?:$SP{0,3}[./\-]$SP{0,3}|$SP{1,3}|$SP{0,3}\n$SP{0,3})"""
        Regex("""(?<![\p{L}\p{N}+])\+?\(?\d+\)?(?:$join?\(?\d+\)?)*""")
    }

/** True when [text] holds an e-mail address or a phone number outside its URLs. */
fun containsPhoneOrEmail(text: String): Boolean =
    EMAIL.containsMatchIn(text) ||
        URL.split(text).any { part -> DIGIT_CHAIN.findAll(part).any { hasPhone(it.value) } }

/** A [chain] of digit groups holds a phone number unless its groups are dates, hours or other numbers. */
private fun hasPhone(chain: String): Boolean {
    val groups = DigitGroups(chain)
    var index = 0
    while (index < groups.size) {
        if (groups.isDate(index)) {
            index += if (groups.isTime(index + DATE_GROUPS)) DATE_GROUPS + 2 else DATE_GROUPS
        } else {
            if ((groups.internationalEnd(index) ?: groups.nationalEnd(index)) != null) return true
            index++
        }
    }
    return false
}

private const val DATE_GROUPS = 3
private val DATE_SEPARATORS = setOf("/", ".", "-")
private val DAYS = 1..31
private val MONTHS = 1..12
private val YEAR_LENGTHS = setOf(2, 4)
private const val LAST_HOUR = 23
private const val LAST_MINUTE = 59

/** A Belgian landline has 9 digits with its leading 0 (02 515 69 09), a mobile (04…) 10. */
private const val LANDLINE_DIGITS = 9
private const val MOBILE_DIGITS = 10

/** Digits after the country code, without the trunk (0): Belgian landline 8 and mobile (4…) 9, France and the Netherlands 9. */
private fun nationalDigits(
    code: String,
    number: String,
): IntRange =
    when (code) {
        "32" -> if (number.startsWith("4")) BELGIAN_MOBILE else BELGIAN_LANDLINE
        "33", "31" -> FRENCH_OR_DUTCH
        else -> OTHER_COUNTRY
    }

private val BELGIAN_LANDLINE = 8..8
private val BELGIAN_MOBILE = 9..9
private val FRENCH_OR_DUTCH = 9..9

/** Luxembourg and Germany: numbers of varied lengths. */
private val OTHER_COUNTRY = 6..11

private val COUNTRY_CODES = listOf("32", "33", "31", "352", "49")

/** Inside a phone number: spaces or a line break, or a dot or a slash with a space on either side, or a dash alone. */
private val PHONE_SEPARATOR = Regex("""$SP*\n?$SP*|$SP?[./]$SP?|-""")

private class DigitGroups(
    val chain: String,
) {
    private val runs = Regex("""\d+""").findAll(chain).toList()
    val size = runs.size

    fun digits(index: Int) = runs[index].value

    /** What separates the group [index] from the one before it. */
    fun separator(index: Int) = chain.substring(runs[index - 1].range.last + 1, runs[index].range.first)

    /** `02.02.27`, `1/7/2027`, `26-04-2027`: a day, a month and a year, with the same separator twice. */
    fun isDate(index: Int) =
        index + 2 < size &&
            separator(index + 1) in DATE_SEPARATORS &&
            separator(index + 2) == separator(index + 1) &&
            digits(index).length <= 2 &&
            digits(index).toInt() in DAYS &&
            digits(index + 1).length <= 2 &&
            digits(index + 1).toInt() in MONTHS &&
            digits(index + 2).length in YEAR_LENGTHS

    /** `09.00` after a date. */
    fun isTime(index: Int) =
        index + 1 < size &&
            separator(index + 1) == "." &&
            digits(index).length <= 2 &&
            digits(index).toInt() <= LAST_HOUR &&
            digits(index + 1).length == 2 &&
            digits(index + 1).toInt() <= LAST_MINUTE

    /** The groups from [index] that a phone number may hold: those joined by the separators of a phone number. */
    private fun candidates(index: Int) =
        (index until size).takeWhile { it == index || PHONE_SEPARATOR.matches(separator(it).replace("(", "").replace(")", "")) }

    /** A trunk written `(0)` after a country code. */
    private fun isTrunk(index: Int) =
        digits(index) == "0" && chain.getOrNull(runs[index].range.first - 1) == '(' && chain.getOrNull(runs[index].range.last + 1) == ')'

    /** The last group of a Belgian number that starts at [index] with its 0: `02 515 69 09`, `(02) 515…`, `0475 123456`. */
    fun nationalEnd(index: Int): Int? {
        val first = digits(index)
        val length = if (first.startsWith("04")) MOBILE_DIGITS else LANDLINE_DIGITS
        val groups = candidates(index)
        val lengths = groups.runningFold(0) { total, group -> total + digits(group).length }.drop(1)
        return groups
            .zip(lengths)
            .firstOrNull { it.second == length }
            ?.first
            ?.takeIf { first.length >= 2 && first.startsWith("0") }
    }

    /** The last group of a number after +32, 0032 or a neighbouring country code. */
    fun internationalEnd(index: Int): Int? {
        val plus = chain.getOrNull(runs[index].range.first - 1) == '+'
        val prefix = if (plus) "" else "00"
        val groups = candidates(index)
        val numbers =
            groups
                .runningFold("") { number, group -> if (isTrunk(group)) number else number + digits(group) }
                .drop(1)
                .map { it.removePrefix(prefix) }
        val code = COUNTRY_CODES.firstOrNull { numbers.last().startsWith(it) }
        return groups
            .indices
            .lastOrNull { code != null && numbers[it].length - code.length in nationalDigits(code, numbers[it].drop(code.length)) }
            ?.let { groups[it] }
            ?.takeIf { plus || digits(index).startsWith("00") }
    }
}
