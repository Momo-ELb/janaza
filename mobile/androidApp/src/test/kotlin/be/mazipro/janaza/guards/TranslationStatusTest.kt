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
    private val allowedKeys =
        mapOf(
            "a_traduire" to setOf("status"),
            "a_relire" to setOf("status", "text", "fr_hash"),
            "relu" to setOf("status", "reviewer", "date", "fr_hash"),
        )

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
                    assertEquals(emptyList(), problems(entry, french.getValue(key)), where)
                }
            }
        }
    }

    @Test
    fun `ADR 0008 fr_hash is the fingerprint used by content`() {
        // Same text and fingerprint as backend/src/test/resources/content-cases/valid/checklists/bxl-inhumation.yaml.
        assertEquals("fedc910fb0532be4", frHash("Fictif : faire constater le décès par un médecin"))
    }

    @Test
    fun `ADR 0008 the status check refuses what each status forbids`() {
        val french = "Fictif : les premières 72 heures"
        val hash = frHash(french)
        val reviewed = mapOf("status" to "relu", "reviewer" to "traducteur natif NL, agence fictive", "date" to "2027-01-15")

        assertEquals(emptyList(), problems(mapOf("status" to "a_traduire"), french))
        assertEquals(emptyList(), problems(mapOf("status" to "a_relire", "text" to "Fictief", "fr_hash" to hash), french))
        assertEquals(emptyList(), problems(reviewed + ("fr_hash" to hash), french))

        assertEquals(listOf("unknown status traduit"), problems(mapOf("status" to "traduit"), french))
        assertEquals(listOf("a_traduire has no text"), problems(mapOf("status" to "a_traduire", "text" to "Fictief"), french))
        assertEquals(listOf("a_relire holds the draft"), problems(mapOf("status" to "a_relire", "fr_hash" to hash), french))
        assertEquals(listOf("relu needs reviewer and date"), problems(mapOf("status" to "relu", "fr_hash" to hash), french))
        assertEquals(
            listOf("French text changed: update the translation, set status a_relire, fr_hash $hash"),
            problems(reviewed + ("fr_hash" to frHash("Fictif : texte précédent")), french),
        )
        // The full SHA-256 under its former name is refused: one fingerprint for the whole project.
        assertEquals(
            listOf("unexpected keys [fr_sha256]", "French text changed: update the translation, set status a_relire, fr_hash $hash"),
            problems(reviewed + ("fr_sha256" to "0".repeat(SHA256_HEX_LENGTH)), french),
        )
    }

    /** What is wrong with the status [entry] of a translation of [french] (ADR 0008, points 3 and 4). */
    private fun problems(
        entry: Map<String, Any?>,
        french: String,
    ): List<String> {
        val status = entry["status"]
        val allowedKeys = allowedKeys[status] ?: return listOf("unknown status $status")
        val unexpected = entry.keys - allowedKeys
        return buildList {
            if (unexpected.isNotEmpty() && status != "a_traduire") add("unexpected keys ${unexpected.sorted()}")
            when (status) {
                "a_traduire" -> if (unexpected.isNotEmpty()) add("a_traduire has no text")
                "a_relire" -> if (entry["text"] !is String) add("a_relire holds the draft")
                "relu" -> if (entry["reviewer"] !is String || entry["date"] == null) add("relu needs reviewer and date")
            }
            if (status != "a_traduire") {
                val expected = frHash(french)
                if (entry["fr_hash"] != expected) {
                    add("French text changed: update the translation, set status a_relire, fr_hash $expected")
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

    /**
     * `fr_hash` (ADR 0008, amendment of 2026-10-29, point 2): the first 16 hex characters of the SHA-256 of the UTF-8
     * bytes of the French text, as the XML parser reads it from values/strings.xml. Same definition as /content.
     */
    private fun frHash(french: String): String =
        MessageDigest
            .getInstance("SHA-256")
            .digest(french.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
            .take(FR_HASH_LENGTH)

    private companion object {
        const val FR_HASH_LENGTH = 16
        const val SHA256_HEX_LENGTH = 64
    }
}
