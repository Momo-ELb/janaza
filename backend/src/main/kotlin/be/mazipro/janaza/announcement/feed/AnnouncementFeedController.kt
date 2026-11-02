package be.mazipro.janaza.announcement.feed

import be.mazipro.janaza.announcement.rules.AnnouncementViews
import be.mazipro.janaza.announcement.rules.Deadlines
import be.mazipro.janaza.announcement.view.PublicAnnouncementPage
import be.mazipro.janaza.api.CursorPagination
import be.mazipro.janaza.api.PROBLEM_JSON
import be.mazipro.janaza.api.Problem
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.headers.Header
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.tags.Tag
import org.springdoc.core.annotations.ParameterObject
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.time.Clock

/** Documentation of the Cache-Control header of the answers that carry announcements (ADR 0004, point 11). */
internal const val NO_STORE_DESCRIPTION = "no-store: an answer that carries an announcement is never kept by a cache"

/**
 * The public feed of the announcements (C3, N5; ADR 0003, point 4 and pre-mortem 4; M2-21 spec, section 3), without an
 * account: a token, if any, is ignored. The feed serves to go to a prayer: today's and the later ones only, published and
 * live, with the formula of gender, never a name, a short id, an id of the announcement nor a time of creation (P1). The
 * rate limit is the reverse proxy's, by IP address (M2-37): no bucket of the backend shared by every client.
 */
@RestController
@RequestMapping("/api/v1/announcements")
@Tag(name = "Announcements")
class AnnouncementFeedController(
    private val service: AnnouncementFeedService,
) {
    @Operation(
        summary = "List the coming funeral prayers",
        description =
            "The published announcements whose prayer is today or later in Brussels, by exactly one criterion of place: the " +
                "commune of the mosque, a circle around lat/lon, or an organization (the mosque of the prayer or the " +
                "organization that published it). By date, then prayer of the day, at the latest until the end of the " +
                "announcement. Anonymous: each client writes the formula of gender in its language; the name is on the page " +
                "of the announcement only. Cursor pagination: reload the whole list rather than keep it.",
    )
    @ApiResponse(
        responseCode = "200",
        description = "The coming prayers",
        headers = [Header(name = "Cache-Control", description = NO_STORE_DESCRIPTION, schema = Schema(type = "string"))],
    )
    @ApiResponse(
        responseCode = "400",
        description =
            "No criterion of place or more than one (on `location`), an invalid parameter, or a cursor unknown, corrupted, " +
                "from before a restart of the API or of another search, reported together",
        content = [Content(mediaType = PROBLEM_JSON, schema = Schema(implementation = Problem::class))],
    )
    @GetMapping
    fun search(
        @ParameterObject params: AnnouncementFeedParams,
    ): PublicAnnouncementPage = service.search(params)
}

@Service
class AnnouncementFeedService(
    private val repository: AnnouncementFeedRepository,
    private val cursors: FeedCursors,
    private val clock: Clock,
) {
    /**
     * A page of the feed at the injected clock: the query keeps the published and live rows of today and later only, and
     * [AnnouncementViews.publicItem] checks them again (two barriers).
     */
    @Transactional(readOnly = true)
    fun search(params: AnnouncementFeedParams): PublicAnnouncementPage {
        val now = clock.instant()
        val query = params.toQuery(cursors)
        val rows = repository.search(query, now, Deadlines.today(now))
        val page = rows.take(query.limit)
        val next = if (rows.size > query.limit) cursors.encode(page.last().cursor(query.criterion)) else null
        return PublicAnnouncementPage(page.mapNotNull { AnnouncementViews.publicItem(it, now) }, CursorPagination(next, next != null))
    }
}
