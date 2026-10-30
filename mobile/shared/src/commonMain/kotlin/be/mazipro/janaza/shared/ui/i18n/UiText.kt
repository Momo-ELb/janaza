package be.mazipro.janaza.shared.ui.i18n

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/**
 * Transformation applied to every UI text read from the resources, before display.
 *
 * The identity in the app. Tests install a pseudo-locale transformation (the ar-XB fallback of ADR 0008, point 7):
 * Android pseudo-locales do not reach Compose Multiplatform resources (spike M3-02, docs/specs/M3-02-spike-rtl.md).
 * Data (phone numbers, addresses from the content, names) does not go through it.
 */
fun interface TextTransform {
    fun transform(text: String): String
}

/** Current [TextTransform]; the identity unless a test provides another one. */
val LocalTextTransform = staticCompositionLocalOf { TextTransform { it } }

/** UI text of [resource] in the current language, through [LocalTextTransform]. */
@Composable
fun uiText(resource: StringResource): String = LocalTextTransform.current.transform(stringResource(resource))

/**
 * UI text of [resource] with its format arguments. Only the template goes through [LocalTextTransform]: the arguments
 * are data (a name, a phone number) and are inserted afterwards, unchanged, the way Compose Multiplatform formats them
 * (`%1$s` or `%1$d`, positional).
 */
@Composable
fun uiText(
    resource: StringResource,
    vararg formatArgs: Any,
): String = formatTemplate(LocalTextTransform.current.transform(stringResource(resource)), formatArgs.map { it.toString() })

/** The placeholders that Compose Multiplatform resources support: `%1$s`, `%2$d`… */
private val FORMAT_PLACEHOLDER = Regex("""%(\d+)\$[ds]""")

/** Replaces each placeholder of [template] with its argument; a missing argument fails, as in Compose Multiplatform. */
internal fun formatTemplate(
    template: String,
    args: List<String>,
): String = FORMAT_PLACEHOLDER.replace(template) { match -> args[match.groupValues[1].toInt() - 1] }

/**
 * Bidirectional isolation (ADR 0008, point 6). Unicode isolates keep a value inserted in a sentence from reordering
 * the sentence around it, and the sentence from reordering the value.
 */
object Bidi {
    private const val LRI = '⁦'
    private const val FSI = '⁨'
    private const val PDI = '⁩'

    /** Always left to right: phone numbers, hours, URLs. "+32 2 000 00 00" never becomes "00 00 000 2 32+". */
    fun ltr(value: String): String = "$LRI$value$PDI"

    /** Direction from the first strong character: a name or a place in Latin script inside an Arabic sentence. */
    fun firstStrong(value: String): String = "$FSI$value$PDI"
}
