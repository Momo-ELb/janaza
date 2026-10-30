package be.mazipro.janaza.content

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** janaza.content (M2-12 spec, section 1): the commit is recorded only when it is one. */
class ContentPropertiesTest {
    @Test
    fun `keeps a git commit, short or full`() {
        assertEquals("abc1234", ContentProperties(gitCommit = "abc1234").gitCommit)
        assertEquals(
            "0123456789abcdef0123456789abcdef01234567",
            ContentProperties(gitCommit = " 0123456789abcdef0123456789abcdef01234567 ").gitCommit,
        )
        assertFalse(ContentProperties(gitCommit = "abc1234").gitCommitIgnored)
    }

    @Test
    fun `records no commit when GIT_COMMIT is blank`() {
        listOf(null, "", "  ").forEach {
            assertNull(ContentProperties(gitCommit = it).gitCommit)
            assertFalse(ContentProperties(gitCommit = it).gitCommitIgnored)
        }
    }

    @Test
    fun `records no commit, and says so, when GIT_COMMIT is not a commit`() {
        listOf("abc123", "ABC1234", "dirty", "0123456789abcdef0123456789abcdef012345678").forEach {
            assertNull(ContentProperties(gitCommit = it).gitCommit, it)
            assertTrue(ContentProperties(gitCommit = it).gitCommitIgnored, it)
        }
    }

    @Test
    fun `reads the content on the classpath, serves only published checklists and withdraws no checklist by default`() {
        val defaults = ContentProperties()

        assertEquals("classpath:content/", defaults.location)
        assertFalse(defaults.serveDrafts)
        assertFalse(defaults.allowWithdrawAllChecklists)
    }
}
