package be.mazipro.janaza.guards

import org.junit.Test
import org.w3c.dom.Element
import org.yaml.snakeyaml.Yaml
import java.io.File
import java.security.MessageDigest
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * ADR 0008, points 3 and 4, for the mobile modules: every French key has a status in nl, ar and tr; the statuses are
 * consistent; the resource files of a language hold reviewed ("relu") texts only.
 */
class TranslationStatusTest {
    private class Catalog(
        val name: String,
        val statusFile: File,
        val valuesDir: File,
    ) {
        fun strings(language: String?): Map<String, String> {
            val file = File(if (language == null) valuesDir else File(valuesDir.parentFile, "values-$language"), "strings.xml")
            if (!file.exists()) return emptyMap()
            val nodes =
                DocumentBuilderFactory
                    .newInstance()
                    .newDocumentBuilder()
                    .parse(file)
                    .getElementsByTagName("string")
            return (0 until nodes.length).associate { index ->
                val element = nodes.item(index) as Element
                element.getAttribute("name") to element.textContent
            }
        }

        @Suppress("UNCHECKED_CAST")
        fun statuses(): Map<String, Map<String, Map<String, Any?>>> =
            statusFile.reader().use { Yaml().load<Map<String, Any?>>(it)["keys"] as Map<String, Map<String, Map<String, Any?>>> }
    }

    private val catalogs =
        listOf(
            Catalog(
                "shared",
                File("../shared/translations.yaml"),
                File("../shared/src/commonMain/composeResources/values"),
            ),
            Catalog("androidApp", File("translations.yaml"), File("src/main/res/values")),
        )
    private val languages = listOf("nl", "ar", "tr")
    private val knownStatuses = setOf("a_traduire", "a_relire", "relu")

    @Test
    fun `ADR 0008 every French key has a status in nl, ar and tr, and no other key has one`() {
        catalogs.forEach { catalog ->
            val french = catalog.strings(null).keys
            val statuses = catalog.statuses()

            assertTrue(french.isNotEmpty(), "${catalog.name}: no French string found")
            assertEquals(french, statuses.keys, "${catalog.name}: keys of translations.yaml")
            statuses.forEach { (key, byLanguage) ->
                assertEquals(languages.toSet(), byLanguage.keys, "${catalog.name}: languages of $key")
            }
        }
    }

    @Test
    fun `ADR 0008 each status carries what it requires`() {
        catalogs.forEach { catalog ->
            val french = catalog.strings(null)
            catalog.statuses().forEach { (key, byLanguage) ->
                byLanguage.forEach { (language, entry) ->
                    val where = "${catalog.name}: $key.$language"
                    val status = entry["status"]
                    assertTrue(status in knownStatuses, "$where: unknown status $status")
                    when (status) {
                        "a_traduire" -> {
                            assertEquals(setOf("status"), entry.keys, "$where: a_traduire has no text")
                        }

                        "a_relire" -> {
                            assertTrue(entry["text"] is String, "$where: a_relire holds the draft")
                            assertEquals(sha256(french.getValue(key)), entry["fr_sha256"], "$where: French text changed")
                        }

                        "relu" -> {
                            assertTrue(entry["reviewer"] is String && entry["date"] != null, "$where: reviewer and date")
                            assertEquals(sha256(french.getValue(key)), entry["fr_sha256"], "$where: French text changed")
                        }
                    }
                }
            }
        }
    }

    @Test
    fun `ADR 0008 resource files of nl, ar and tr hold reviewed texts only`() {
        catalogs.forEach { catalog ->
            val statuses = catalog.statuses()
            languages.forEach { language ->
                val unreviewed =
                    catalog.strings(language).keys.filter { key -> statuses[key]?.get(language)?.get("status") != "relu" }
                assertEquals(emptyList(), unreviewed, "${catalog.name}: values-$language holds texts not reviewed")
            }
        }
    }

    private fun sha256(text: String): String =
        MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }
}
