package be.mazipro.janaza.content.importer

import be.mazipro.janaza.content.ContentCase
import be.mazipro.janaza.content.ContentProperties
import be.mazipro.janaza.content.ContentTree
import be.mazipro.janaza.content.REPOSITORY_CONTENT
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The content files under a resource location (M2-12 spec, section 1): the same as validateContent reads from content/. */
class ContentLocationTests {
    // The test classpath holds build/resources/main, the output of processResources, not the jar: the same files as
    // bootJar packs into BOOT-INF/classes.
    @Test
    fun `M2-12 processResources embeds the content and the schemas of the repository, nothing else`() {
        val embedded = readContent(ContentProperties.DEFAULT_LOCATION)
        val repository = ContentTree.read(REPOSITORY_CONTENT)

        assertEquals(repository.files.map { it.path }, embedded.files.map { it.path })
        assertEquals(repository.schemas.map { it.path }, embedded.schemas.map { it.path })
        repository.files.zip(embedded.files).forEach { (expected, actual) ->
            assertContentEquals(expected.bytes, actual.bytes, actual.path)
        }
        assertTrue(embedded.files.any { it.path == "checklists/bxl-inhumation.yaml" })
        assertTrue(embedded.schemas.none { "examples" in it.path })
    }

    @Test
    fun `reads a folder given as a file location, a stray file included`(
        @TempDir root: Path,
    ) {
        val case = ContentCase.load("valid")
        case.writeTo(root)
        root
            .resolve("directory/autres")
            .createDirectories()
            .resolve("fictif.txt")
            .writeText("Fictif")

        val read = readContent(root.toUri().toString().removeSuffix("/"))

        assertEquals((case.tree().files.map { it.path } + "directory/autres/fictif.txt").sorted(), read.files.map { it.path })
        assertEquals(case.tree().schemas.map { it.path }, read.schemas.map { it.path })
    }

    @Test
    fun `reads nothing at a location that does not exist`() {
        val read = readContent("classpath:no-content/")

        assertEquals(emptyList(), read.files)
        assertEquals(emptyList(), read.schemas)
    }
}
