package be.mazipro.janaza.content

import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.Arguments.arguments
import org.junit.jupiter.params.provider.MethodSource
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** Rule `yaml` (M2-11 spec, sections 2 and 8.2): what a content file may be, read with the YAML 1.2 core schema. */
class ContentYamlTests {
    @ParameterizedTest(name = "{0}")
    @MethodSource("refusedFiles")
    fun `yaml refuses a file that hides a value or is not one UTF-8 document`(
        case: String,
        bytes: ByteArray,
        expected: String,
    ) {
        val refused = assertIs<YamlResult.Refused>(readYaml(bytes))

        assertEquals(listOf(expected), refused.problems, case)
    }

    @Test
    fun `yaml reads an unquoted hour and NO as the strings they are, never as a number or a boolean (YAML 1_1)`() {
        val tree = assertIs<YamlResult.Read>(readYaml("opens: 09:00\nshroud: NO\nyes: on\n".toByteArray())).tree

        assertEquals("09:00", tree["opens"].stringOrNull())
        assertEquals("NO", tree["shroud"].stringOrNull())
        assertEquals("on", tree["yes"].stringOrNull())
    }

    @Test
    fun `yaml reads numbers, booleans and null as the core schema types them`() {
        val tree =
            assertIs<YamlResult.Read>(
                readYaml(
                    (
                        "count: 120\nlat: 50.818\nbig: 123456789012\nhuge: 123456789012345678901\n" +
                            "always_open: true\nnote: null\n"
                    ).toByteArray(),
                ),
            ).tree

        assertTrue(tree["count"].isInt)
        assertTrue(tree["lat"].isDouble)
        assertTrue(tree["big"].isLong)
        assertTrue(tree["huge"].isBigInteger)
        assertTrue(tree["always_open"].booleanValue())
        assertTrue(tree["note"].isNull)
    }

    @Test
    fun `yaml reads an empty file as null, which the schema refuses`() {
        assertTrue(assertIs<YamlResult.Read>(readYaml(ByteArray(0))).tree.isNull)
    }

    @Test
    fun `yaml never quotes the text of the file in its messages`() {
        val secret = "Fictif secret"
        listOf(
            "a: \"$secret\"\na: 2\n",
            "a: &$secret 1\n",
            "a: [\"$secret\"\n",
        ).forEach { text ->
            val refused = assertIs<YamlResult.Refused>(readYaml(text.toByteArray()))
            refused.problems.forEach { assertTrue("Fictif" !in it, it) }
        }
    }

    companion object {
        @JvmStatic
        fun refusedFiles(): List<Arguments> =
            listOf(
                arguments("a duplicate key", "a: 1\nb: 2\na: 3\n".toByteArray(), "duplicate key at line 3, column 1"),
                arguments("an anchor", "a: &x 1\n".toByteArray(), "anchor at line 1, column 4: anchors are not allowed"),
                arguments("an alias", "a: 1\nb: *x\n".toByteArray(), "alias at line 2, column 4: aliases are not allowed"),
                arguments("two documents", "a: 1\n---\nb: 2\n".toByteArray(), "more than one document at line 2, column 1"),
                arguments("a tag", "a: !!str 1\n".toByteArray(), "tag at line 1, column 4: tags are not allowed"),
                arguments(
                    "a merge key",
                    "a: {b: 1}\nc:\n  <<: {b: 2}\n".toByteArray(),
                    "merge key at line 3, column 3: merge keys are not allowed",
                ),
                arguments("a Latin-1 file", "note: Fictif décès\n".toByteArray(Charsets.ISO_8859_1), "not valid UTF-8"),
                arguments("malformed YAML", "a: [1, 2\n".toByteArray(), "not valid YAML at line 2, column 1"),
            )
    }
}
