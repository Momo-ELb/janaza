package be.mazipro.janaza.announcement.rules

import java.text.Normalizer

/**
 * The name of the deceased as the API accepts it (M2-17 spec, section 5.3; ADR 0003, point 4). The database refuses the
 * same names and more (announcement_name_format, V10): every name the API accepts is accepted there (parity test).
 */
object DeceasedNames {
    const val MIN_LENGTH = 2
    const val MAX_LENGTH = 80

    /** The error of a name of the wrong format: it never quotes the name. */
    const val FORMAT_MESSAGE = "must be $MIN_LENGTH to $MAX_LENGTH letters, spaces, apostrophes, hyphens or periods, starting with a letter"

    /** The fictitious marker (CLAUDE.md): the only names of the test mode, in every environment (E1). */
    const val FICTITIOUS_MARKER = "Fictif"

    private val SPACES = Regex("\\p{Zs}+")

    /**
     * A letter of any script first; then letters, spaces, the apostrophes ' and ’, hyphens, periods, and the Arabic
     * diacritics (harakat): the nonspacing marks of U+0600 to U+06FF that are Alphabetic, as glibc's [[:alpha:]] of the
     * database classifies them (U+0658, U+06DF, U+06E0 and U+06EA to U+06EC are not; tech-lead review of M2-23, exhaustive
     * parity test in AnnouncementTableTests). No digit of any script (\p{N}), no control or format character (RLM, LRM,
     * ZWJ), no other mark: refused, never removed silently.
     */
    private val FORMAT = Regex("^\\p{L}(?:[\\p{L} '’.\\-]|[\\p{Mn}&&[\\x{0600}-\\x{06FF}]&&\\p{IsAlphabetic}])*$")

    /**
     * [raw] as stored: in Unicode NFC (a decomposed "é" becomes the composed letter, which the database accepts), every
     * Unicode space (\p{Zs}, the no-break space included) a single space, without leading or trailing space. Nothing
     * else is removed: a tab or a line feed stays, and the format refuses it.
     */
    fun normalize(raw: String): String = SPACES.replace(Normalizer.normalize(raw, Normalizer.Form.NFC), " ").trim(' ')

    /** True when the normalized [name] has the format of a name: [MIN_LENGTH] to [MAX_LENGTH] code points, see [FORMAT]. */
    fun isValid(name: String): Boolean = name.codePointCount(0, name.length) in MIN_LENGTH..MAX_LENGTH && FORMAT.matches(name)

    /** True for "Fictif" and for a name that starts with "Fictif ": what the test mode accepts. */
    fun isFictitious(name: String): Boolean = name == FICTITIOUS_MARKER || name.startsWith("$FICTITIOUS_MARKER ")
}
