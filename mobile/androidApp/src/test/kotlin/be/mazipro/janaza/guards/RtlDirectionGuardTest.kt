package be.mazipro.janaza.guards

import org.junit.Test
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * ADR 0008, point 6: the UI code uses start and end only, never left, right or absolute directions, and directional
 * icons come from Icons.AutoMirrored. Spike M3-02 (docs/specs/M3-02-spike-rtl.md, section 5): every UI text goes
 * through uiText(), never through stringResource() directly, or the ar-XB screenshots would not see it.
 * Reads the main sources of the app and of shared, line by line (comment lines skipped).
 */
class RtlDirectionGuardTest {
    /** A forbidden form; [allowedIn] lists the files (path suffixes) that may use it. */
    private class Rule(
        val name: String,
        val pattern: Regex,
        val allowedIn: Set<String> = emptySet(),
    )

    private val rules =
        listOf(
            Rule(
                "left/right alignment or arrangement",
                Regex("""\b(TextAlign|Alignment|Arrangement)\.(Top|Center|Bottom)?(Left|Right)\b"""),
            ),
            // No word boundary before Absolute: BiasAbsoluteAlignment, AbsoluteRoundedCornerShape and
            // AbsoluteCutCornerShape are absolute too.
            Rule("absolute alignment, arrangement or shape", Regex("""Absolute[A-Z]\w*|\bArrangement\s*\.\s*Absolute\b""")),
            Rule("absolute padding or offset", Regex("""absolute(Padding|Offset)\b""")),
            Rule("left/right named argument", Regex("""\b(left|right)\s*=(?!=)""")),
            // Reading LocalLayoutDirection.current is fine; providing it (provides, .provides(), providesDefault),
            // aliasing it or handing it around is not.
            Rule(
                "forced layout direction",
                Regex("""^(?!import\s).*\bLocalLayoutDirection\b(?!\s*\.\s*current\b)|\bLocalLayoutDirection\s+as\s"""),
            ),
            Rule(
                "directional icon that does not mirror",
                Regex(
                    """(\bicons\.(filled|outlined|rounded|sharp|twotone)|\bIcons\.(Default|Filled|Outlined|Rounded|Sharp|TwoTone))""" +
                        """\.($DIRECTIONAL_ICONS)\b""",
                ),
            ),
            Rule(
                "UI text read without uiText()",
                Regex("""\b(stringResource|pluralStringResource|stringArrayResource)\b"""),
                allowedIn = setOf(UI_TEXT_FILE),
            ),
        )

    private val sourceRoots =
        listOf(File("src/main/kotlin")) +
            (File("../shared/src").listFiles { file -> file.name.endsWith("Main") }?.map { File(it, "kotlin") } ?: emptyList())

    @Test
    fun `N3 the UI code uses start and end only, and reads its texts through uiText`() {
        val files = sourceRoots.flatMap { root -> root.walkTopDown().filter { it.extension == "kt" }.toList() }
        assertTrue(files.size >= MIN_FILES, "the guard read ${files.size} files: wrong working directory?")
        assertTrue(files.any { it.invariantSeparatorsPath.endsWith(UI_TEXT_FILE) }, "$UI_TEXT_FILE not found")

        val violations =
            files.flatMap { file ->
                file.readLines().withIndex().flatMap { (index, line) ->
                    violationsIn(line, file.invariantSeparatorsPath).map { rule -> "${file.path}:${index + 1}: $rule" }
                }
            }

        assertTrue(violations.isEmpty(), violations.joinToString("\n"))
    }

    @Test
    fun `N3 the guard catches each forbidden form with its rule`() {
        val forbidden =
            mapOf(
                "Text(text, textAlign = TextAlign.Left)" to "left/right alignment or arrangement",
                "Box(contentAlignment = Alignment.CenterRight)" to "left/right alignment or arrangement",
                "Row(horizontalArrangement = Arrangement.Absolute.Left)" to "absolute alignment, arrangement or shape",
                "Box(contentAlignment = AbsoluteAlignment.TopLeft)" to "absolute alignment, arrangement or shape",
                "Box(contentAlignment = BiasAbsoluteAlignment(-1f, 0f))" to "absolute alignment, arrangement or shape",
                "shape = AbsoluteRoundedCornerShape(topLeftPercent = 50)" to "absolute alignment, arrangement or shape",
                "Modifier.absolutePadding(top = 8.dp)" to "absolute padding or offset",
                "Modifier.absoluteOffset(x = 4.dp)" to "absolute padding or offset",
                "PaddingValues(right = 4.dp)" to "left/right named argument",
                "CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr)" to "forced layout direction",
                "CompositionLocalProvider(LocalLayoutDirection.provides(LayoutDirection.Ltr))" to "forced layout direction",
                "CompositionLocalProvider(LocalLayoutDirection providesDefault LayoutDirection.Ltr)" to
                    "forced layout direction",
                // CompositionLocalProvider(<line break> LocalLayoutDirection <line break> provides …): the line alone.
                "LocalLayoutDirection" to "forced layout direction",
                "import androidx.compose.ui.platform.LocalLayoutDirection as Direction" to "forced layout direction",
                "import androidx.compose.material.icons.filled.ArrowBack" to "directional icon that does not mirror",
                "imageVector = Icons.Filled.ArrowBack" to "directional icon that does not mirror",
                "imageVector = Icons.Default.ArrowBack" to "directional icon that does not mirror",
                "imageVector = Icons.Outlined.KeyboardArrowRight" to "directional icon that does not mirror",
                "imageVector = androidx.compose.material.icons.Icons.Rounded.Send" to "directional icon that does not mirror",
                "Text(stringResource(Res.string.entry_title))" to "UI text read without uiText()",
                "Text(pluralStringResource(Res.plurals.steps, count, count))" to "UI text read without uiText()",
                "import org.jetbrains.compose.resources.stringResource" to "UI text read without uiText()",
                "import androidx.compose.ui.res.stringResource" to "UI text read without uiText()",
            )
        val allowed =
            listOf(
                "Modifier.padding(start = 8.dp, end = 4.dp)",
                "Alignment.Start",
                "Alignment.CenterEnd",
                "TextAlign.Start",
                "BiasAlignment(-1f, 0f)",
                "import androidx.compose.material.icons.automirrored.filled.ArrowBack",
                "imageVector = Icons.AutoMirrored.Filled.ArrowBack",
                "imageVector = Icons.AutoMirrored.Outlined.List",
                "imageVector = Icons.Filled.Phone",
                "import androidx.compose.material.icons.filled.Person",
                "style.copy(textDirection = TextDirection.Ltr)",
                "if (left == right) return",
                "val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl",
                "import androidx.compose.ui.platform.LocalLayoutDirection",
                "Text(uiText(Res.string.entry_title))",
                "Text(uiText(Res.string.step_count, count))",
                "// stringResource() would bypass the pseudo-locale",
                " * Icons.Filled.ArrowBack does not mirror.",
            )

        forbidden.forEach { (line, rule) -> assertEquals(listOf(rule), violationsIn(line, "shared/ui/Screen.kt"), line) }
        assertEquals(emptyList(), allowed.filter { violationsIn(it, "shared/ui/Screen.kt").isNotEmpty() })
    }

    @Test
    fun `N3 only UiText_kt may call stringResource`() {
        val definition = "fun uiText(resource: StringResource): String = LocalTextTransform.current.transform(stringResource(resource))"

        assertEquals(emptyList(), violationsIn(definition, "../shared/src/commonMain/kotlin/$UI_TEXT_FILE"))
        assertEquals(listOf("UI text read without uiText()"), violationsIn(definition, "shared/ui/entry/EntryScreen.kt"))
    }

    private fun violationsIn(
        line: String,
        path: String,
    ): List<String> {
        val code = line.trim()
        if (code.startsWith("//") || code.startsWith("*") || code.startsWith("/*")) return emptyList()
        return rules
            .filter { rule -> rule.allowedIn.none { path.endsWith(it) } && rule.pattern.containsMatchIn(code) }
            .map { it.name }
    }

    private companion object {
        /** The app and shared hold more files than this: fewer means the paths are wrong. */
        const val MIN_FILES = 10

        /** The single place that reads UI texts from the resources (spike M3-02). */
        const val UI_TEXT_FILE = "be/mazipro/janaza/shared/ui/i18n/UiText.kt"

        /** Icons that point a direction: they must come from Icons.AutoMirrored. */
        const val DIRECTIONAL_ICONS =
            "ArrowBack|ArrowForward|ArrowBackIos|ArrowBackIosNew|ArrowForwardIos|ArrowLeft|ArrowRight|" +
                "KeyboardArrowLeft|KeyboardArrowRight|NavigateBefore|NavigateNext|FirstPage|LastPage|" +
                "List|Send|ExitToApp|Logout|Login"
    }
}
