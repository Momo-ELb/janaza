package be.mazipro.janaza.guards

import org.junit.Test
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * ADR 0008, point 6: the UI code uses start and end only, never left, right or absolute directions, and directional
 * icons come from Icons.AutoMirrored. Reads the main sources of the app and of shared (comments skipped).
 */
class RtlDirectionGuardTest {
    private val rules =
        mapOf(
            "left/right alignment or arrangement" to
                Regex("""\b(TextAlign|Alignment|Arrangement)\.(Top|Center|Bottom)?(Left|Right)\b"""),
            "absolute alignment" to Regex("""\b(AbsoluteAlignment|Arrangement\.Absolute)\b"""),
            "absolute padding or offset" to Regex("""\babsolute(Padding|Offset)\b"""),
            "left/right named argument" to Regex("""\b(left|right)\s*=(?!=)"""),
            "forced layout direction" to Regex("""\bLocalLayoutDirection\s+provides\b"""),
            "directional icon that does not mirror" to
                Regex(
                    """\bicons\.(filled|outlined|rounded|sharp|twotone)\.""" +
                        """(ArrowBack|ArrowForward|KeyboardArrowLeft|KeyboardArrowRight|List|Send|ExitToApp|Logout|Login)\b""",
                ),
        )

    private val sourceRoots =
        listOf(File("src/main/kotlin")) +
            (File("../shared/src").listFiles { file -> file.name.endsWith("Main") }?.map { File(it, "kotlin") } ?: emptyList())

    @Test
    fun `N3 the UI code uses start and end only`() {
        val files = sourceRoots.flatMap { root -> root.walkTopDown().filter { it.extension == "kt" }.toList() }
        assertTrue(files.size >= MIN_FILES, "the guard read ${files.size} files: wrong working directory?")

        val violations =
            files.flatMap { file ->
                file.readLines().withIndex().flatMap { (index, line) ->
                    violationsIn(line).map { rule -> "${file.path}:${index + 1}: $rule" }
                }
            }

        assertTrue(violations.isEmpty(), violations.joinToString("\n"))
    }

    @Test
    fun `N3 the guard catches each forbidden form`() {
        val forbidden =
            listOf(
                "Text(text, textAlign = TextAlign.Left)",
                "Box(contentAlignment = Alignment.CenterRight)",
                "Row(horizontalArrangement = Arrangement.Absolute.Left)",
                "Modifier.absolutePadding(left = 8.dp)",
                "PaddingValues(right = 4.dp)",
                "CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr)",
                "import androidx.compose.material.icons.filled.ArrowBack",
            )
        val allowed =
            listOf(
                "Modifier.padding(start = 8.dp, end = 4.dp)",
                "Alignment.Start",
                "TextAlign.Start",
                "import androidx.compose.material.icons.automirrored.filled.ArrowBack",
                "style.copy(textDirection = TextDirection.Ltr)",
                "if (left == right) return",
            )

        assertEquals(emptyList(), forbidden.filter { violationsIn(it).isEmpty() })
        assertEquals(emptyList(), allowed.filter { violationsIn(it).isNotEmpty() })
    }

    private fun violationsIn(line: String): List<String> {
        val code = line.trim()
        if (code.startsWith("//") || code.startsWith("*") || code.startsWith("/*")) return emptyList()
        return rules.filterValues { it.containsMatchIn(code) }.keys.toList()
    }

    private companion object {
        /** The app and shared hold more files than this: fewer means the paths are wrong. */
        const val MIN_FILES = 10
    }
}
