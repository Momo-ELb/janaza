package be.mazipro.janaza.testing

import be.mazipro.janaza.shared.ui.i18n.TextTransform
import kotlin.math.ceil

/**
 * Test-only text provider of ADR 0008, point 7: Android pseudo-locales do not transform Compose Multiplatform
 * resources (PseudoLocaleSpikeTest), so the RTL tests transform the French text the way AAPT2 would.
 * The algorithms copy AAPT2 (PseudolocaleGenerator): PseudoLocaleSpikeTest compares them with what AAPT2 writes for
 * the Android resource app_name.
 */
object PseudoLocales {
    private const val RLM = "‏"
    private const val RLO = "‮"
    private const val PDF = "‬"

    /** Filler words of AAPT2's en-XA expansion. */
    private const val EXPANSION =
        "one two three four five six seven eight nine ten eleven twelve thirteen fourteen fifteen sixteen seventeen " +
            "eighteen nineteen twenty"

    /** ar-XB as AAPT2 writes it: every word becomes RLM RLO word PDF RLM, so it reads right to left. */
    fun bidi(text: String): String = Regex("\\S+").replace(text) { word -> "$RLM$RLO${word.value}$PDF$RLM" }

    /** en-XA lengthening as AAPT2 writes it: filler words for half the length, up to the end of a word. */
    fun expand(text: String): String {
        val wanted = ceil(text.length / 2.0).toInt().coerceAtMost(EXPANSION.length)
        val end = EXPANSION.indexOf(' ', wanted).takeIf { it >= 0 } ?: EXPANSION.length
        return "$text ${EXPANSION.substring(0, end)}"
    }

    /** The RTL fallback of ADR 0008: lengthened, then reversed word by word with RTL marks. */
    val ArXbFallback = TextTransform { bidi(expand(it)) }
}
