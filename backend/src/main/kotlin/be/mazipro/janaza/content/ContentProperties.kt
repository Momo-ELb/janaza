package be.mazipro.janaza.content

import org.springframework.boot.context.properties.ConfigurationProperties

/**
 * The content imported at startup and served by the API (ADR 0006, point 6 and amendment of 2026-10-29; M2-12 spec,
 * section 1), under `janaza.content`.
 */
@ConfigurationProperties("janaza.content")
class ContentProperties(
    /** JANAZA_CONTENT_LOCATION: the root of the content, `classpath:content/` (the files embedded in the jar) by default. */
    val location: String = DEFAULT_LOCATION,
    /** JANAZA_CONTENT_SERVE_DRAFTS: serve the DRAFT and IN_REVIEW checklists too (S1). Never true at the public launch. */
    val serveDrafts: Boolean = false,
    /** GIT_COMMIT: the commit of the image, recorded in content_import; blank outside an image built with it. */
    gitCommit: String? = null,
    /**
     * JANAZA_CONTENT_ALLOW_WITHDRAW_ALL_CHECKLISTS: lets an import withdraw every checklist at once, which is refused
     * otherwise (M2-12 amendment of 2026-10-29, point 3). For the one deployment that means it, never left on.
     */
    val allowWithdrawAllChecklists: Boolean = false,
) {
    private val givenCommit: String? = gitCommit?.trim()?.ifEmpty { null }

    /**
     * The commit recorded in content_import: GIT_COMMIT when it is a git commit (7 to 40 lower-case hexadecimal digits),
     * null otherwise. The image build refuses any other value; bootRun, or an image built another way, may not.
     */
    val gitCommit: String? = givenCommit?.takeIf { GIT_COMMIT.matches(it) }

    /** GIT_COMMIT is set but is not a git commit: the import records NULL and says so. */
    val gitCommitIgnored: Boolean get() = givenCommit != null && gitCommit == null

    companion object {
        const val DEFAULT_LOCATION = "classpath:content/"

        /** The shape of content_import.git_commit (V5). */
        private val GIT_COMMIT = Regex("^[0-9a-f]{7,40}$")
    }
}
