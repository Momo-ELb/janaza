package be.mazipro.janaza.guards

import android.content.pm.ApplicationInfo
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.w3c.dom.Element
import java.io.File
import java.util.Properties
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/** ADR 0003 and ADR 0007 (R5): no Android backup, no device-to-device transfer of the app data (N6). */
@RunWith(RobolectricTestRunner::class)
class BackupExclusionTest {
    private val domains =
        setOf(
            "root",
            "file",
            "database",
            "sharedpref",
            "external",
            "device_root",
            "device_file",
            "device_database",
            "device_sharedpref",
        )

    @Test
    fun `N6 the app does not allow Android backup`() {
        val flags = RuntimeEnvironment.getApplication().applicationInfo.flags

        assertEquals(0, flags and ApplicationInfo.FLAG_ALLOW_BACKUP)
    }

    @Test
    fun `N6 the source manifest turns backup off and points to both rule files`() {
        assertBackupAttributes(File("src/main/AndroidManifest.xml"))
    }

    @Test
    fun `N6 the merged manifest turns backup off and points to both rule files`() {
        // The manifest merged with the libraries, as Robolectric reads it: a library or a tools:replace cannot turn
        // backup back on without failing here. The Android Gradle plugin names it in test_config.properties, on the
        // test classpath, which the Robolectric sandbox does not see: read it from the system class loader.
        val config =
            Properties().apply {
                val stream = ClassLoader.getSystemResourceAsStream("com/android/tools/test_config.properties")
                stream.use { load(assertNotNull(it, "test_config.properties of the Android Gradle plugin not found")) }
            }
        val merged = File(assertNotNull(config.getProperty("android_merged_manifest"), "android_merged_manifest"))

        assertBackupAttributes(merged)
    }

    @Test
    fun `N6 every domain is excluded from cloud backup and from device transfer`() {
        val rules = parse("src/main/res/xml/data_extraction_rules.xml")

        listOf("cloud-backup", "device-transfer").forEach { section ->
            assertExcludesEverything(rules.getElementsByTagName(section).item(0) as Element, section)
        }
    }

    @Test
    fun `N6 every domain is excluded from backup on Android 10 and 11`() {
        assertExcludesEverything(parse("src/main/res/xml/backup_rules.xml"), "full-backup-content")
    }

    private fun assertBackupAttributes(manifest: File) {
        val application =
            DocumentBuilderFactory
                .newInstance()
                .apply { isNamespaceAware = true }
                .newDocumentBuilder()
                .parse(manifest)
                .documentElement
                .getElementsByTagName("application")
                .item(0) as Element
        val attributes = BACKUP_ATTRIBUTES.keys.associateWith { application.getAttributeNS(ANDROID_NS, it) }

        assertEquals(BACKUP_ATTRIBUTES, attributes, manifest.path)
    }

    private fun parse(path: String): Element =
        DocumentBuilderFactory
            .newInstance()
            .newDocumentBuilder()
            .parse(File(path))
            .documentElement

    private fun assertExcludesEverything(
        element: Element,
        section: String,
    ) {
        val excluded =
            element
                .getElementsByTagName("exclude")
                .let { nodes -> (0 until nodes.length).map { nodes.item(it) as Element } }
                .filter { it.getAttribute("path") == "." }
                .map { it.getAttribute("domain") }
                .toSet()

        assertEquals(domains, excluded, section)
        assertEquals(0, element.getElementsByTagName("include").length, "$section includes something")
    }

    private companion object {
        const val ANDROID_NS = "http://schemas.android.com/apk/res/android"

        /** Removing any of these from the manifest turns some Android backup or transfer back on. */
        val BACKUP_ATTRIBUTES =
            mapOf(
                "allowBackup" to "false",
                "dataExtractionRules" to "@xml/data_extraction_rules",
                "fullBackupContent" to "@xml/backup_rules",
            )
    }
}
