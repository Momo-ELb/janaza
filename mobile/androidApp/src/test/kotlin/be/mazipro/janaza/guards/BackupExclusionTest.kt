package be.mazipro.janaza.guards

import android.content.pm.ApplicationInfo
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.test.assertEquals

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
}
