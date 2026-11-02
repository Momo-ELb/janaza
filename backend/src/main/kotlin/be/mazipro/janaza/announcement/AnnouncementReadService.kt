package be.mazipro.janaza.announcement

import be.mazipro.janaza.account.AccountRepository
import be.mazipro.janaza.announcement.lifecycle.ANNOUNCEMENT_NOT_FOUND
import be.mazipro.janaza.announcement.lifecycle.AnnouncementRepository
import be.mazipro.janaza.announcement.lifecycle.AnnouncementTransitions
import be.mazipro.janaza.announcement.rules.AnnouncementViews
import be.mazipro.janaza.announcement.view.AdminAnnouncementPage
import be.mazipro.janaza.announcement.view.AdminAnnouncementView
import be.mazipro.janaza.announcement.view.AnnouncementPageView
import be.mazipro.janaza.announcement.view.PublisherAnnouncementPage
import be.mazipro.janaza.announcement.view.PublisherAnnouncementView
import be.mazipro.janaza.api.ApiExceptionHandler
import be.mazipro.janaza.api.CursorPagination
import be.mazipro.janaza.api.ForbiddenException
import be.mazipro.janaza.api.GoneException
import be.mazipro.janaza.api.InvalidParameterException
import be.mazipro.janaza.api.NotFoundException
import be.mazipro.janaza.api.OpaqueCursor
import be.mazipro.janaza.api.ParameterError
import be.mazipro.janaza.audit.AuditActor
import be.mazipro.janaza.publisher.PublisherRepository
import be.mazipro.janaza.security.FirebaseUid
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** The detail of the 410 of the page of a withdrawn announcement (ADR 0005, point 3; M2-21 spec, section 4). */
const val ANNOUNCEMENT_WITHDRAWN = "This announcement was withdrawn"

/** The page sizes of the lists of the publisher and of the team. */
const val DEFAULT_LIST_LIMIT = 50
const val MAX_LIST_LIMIT = 100

/**
 * The reads of the announcements outside the public feed (C5, E1, F3, N5; M2-21 spec, sections 4 to 6): the page for the
 * public pages (Astro), the private log of the publishers and the moderation of the team, with the team's review. Every
 * view comes from [AnnouncementViews]: the name until name_expires_at only. A publisher reads the announcements of the
 * organizations it is an active publisher of, chosen by announcement.organization_id, never by mosque_id (P6).
 */
@Service
class AnnouncementReadService(
    private val accounts: AccountRepository,
    private val publishers: PublisherRepository,
    private val announcements: AnnouncementRepository,
    private val reads: AnnouncementReadRepository,
    private val transitions: AnnouncementTransitions,
    private val clock: Clock,
) {
    /**
     * The page /{shortId} (ADR 0005, points 2 and 3): published and live, the view, with the name before name_expires_at;
     * withdrawn before its end, 410; a draft, an announcement expired or past its end, or a short id unknown or malformed,
     * the same 404 as an unknown route.
     */
    @Transactional(readOnly = true)
    fun page(shortId: String): AnnouncementPageView {
        val now = clock.instant()
        val record = shortId.takeIf(SHORT_ID::matches)?.let(reads::byShortId)
        return when (val page = record?.let { AnnouncementViews.page(it, now) } ?: AnnouncementViews.Page.NotFound) {
            is AnnouncementViews.Page.Published -> page.view
            AnnouncementViews.Page.Withdrawn -> throw GoneException(ANNOUNCEMENT_WITHDRAWN)
            AnnouncementViews.Page.NotFound -> throw NotFoundException(ApiExceptionHandler.UNKNOWN_ROUTE_DETAIL)
        }
    }

    /**
     * A page of the private log (C5; M2-21 spec, section 5): the announcements of the organizations of the account, of
     * [organizationId] only if given (another organization: an empty list), of [status] only if given.
     */
    @Transactional
    fun privateLog(
        uid: FirebaseUid,
        organizationId: UUID?,
        status: AnnouncementStatus?,
        limit: Int,
        cursor: String?,
    ): PublisherAnnouncementPage {
        val now = clock.instant()
        val organizations = organizationsOf(uid, now).filter { organizationId == null || it == organizationId }
        val errors = mutableListOf<ParameterError>()
        checkLimit(limit, errors)
        val after = cursor?.let { decode(it, errors) { (date, id) -> LocalDate.parse(date) to UUID.fromString(id) } }
        if (errors.isNotEmpty()) throw InvalidParameterException(errors)
        val rows =
            if (organizations.isEmpty()) emptyList() else reads.privateLog(organizations, status, after?.first, after?.second, limit + 1)
        val page = rows.take(limit)
        val next = if (rows.size > limit) page.last().let { OpaqueCursor.encode(it.prayerDate, it.id) } else null
        return PublisherAnnouncementPage(page.map { AnnouncementViews.forPublisher(it, now) }, CursorPagination(next, next != null))
    }

    /** An announcement of the private log; 404 when unknown or of another organization (P6). */
    @Transactional
    fun privateLogEntry(
        uid: FirebaseUid,
        id: UUID,
    ): PublisherAnnouncementView {
        val now = clock.instant()
        val organizations = organizationsOf(uid, now)
        val record =
            announcements.find(id)?.takeIf { it.organization.id in organizations } ?: throw NotFoundException(ANNOUNCEMENT_NOT_FOUND)
        return AnnouncementViews.forPublisher(record, now)
    }

    /** A page of the team's list (E1, F3; M2-21 spec, section 6), never searched by name. */
    @Transactional
    fun moderation(
        uid: FirebaseUid,
        filter: AdminAnnouncementFilter,
        limit: Int,
        cursor: String?,
    ): AdminAnnouncementPage {
        val now = clock.instant()
        admin(uid, now)
        val errors = mutableListOf<ParameterError>()
        if (filter.shortId != null && !SHORT_ID.matches(filter.shortId)) errors += ParameterError("shortId", "must be 10 letters or digits")
        checkLimit(limit, errors)
        val after = cursor?.let { decode(it, errors) { (createdAt, id) -> Instant.parse(createdAt) to UUID.fromString(id) } }
        if (errors.isNotEmpty()) throw InvalidParameterException(errors)
        val rows = reads.moderation(filter, now, after?.first, after?.second, limit + 1)
        val page = rows.take(limit)
        val next = if (rows.size > limit) page.last().let { OpaqueCursor.encode(it.createdAt, it.id) } else null
        return AdminAnnouncementPage(page.map { AnnouncementViews.forAdmin(it, now) }, CursorPagination(next, next != null))
    }

    /** Any announcement, as the team sees it; 404 when unknown. */
    @Transactional
    fun get(
        uid: FirebaseUid,
        id: UUID,
    ): AdminAnnouncementView {
        val now = clock.instant()
        admin(uid, now)
        return AnnouncementViews.forAdmin(announcements.find(id) ?: throw NotFoundException(ANNOUNCEMENT_NOT_FOUND), now)
    }

    /** The team's review after the publication (E1; ADR 0003, point 5): idempotent, audited when it writes. */
    @Transactional
    fun review(
        uid: FirebaseUid,
        id: UUID,
    ): AdminAnnouncementView {
        val now = clock.instant()
        val result = transitions.review(id, AuditActor.Account(admin(uid, now)))
        return AnnouncementViews.forAdmin(result.record, now)
    }

    /** The organizations the account [uid] is an active publisher of. */
    private fun organizationsOf(
        uid: FirebaseUid,
        now: Instant,
    ): List<UUID> {
        // The role was checked before the controller: an account exists unless just deleted.
        val accountId = accounts.lock(uid, now) ?: throw ForbiddenException()
        return publishers.activeOf(accountId, now).map { it.organization.id }
    }

    /** The admin account of [uid]: `is_admin` was read in the database before the controller. */
    private fun admin(
        uid: FirebaseUid,
        now: Instant,
    ): UUID = accounts.lock(uid, now) ?: throw ForbiddenException()

    private fun checkLimit(
        limit: Int,
        errors: MutableList<ParameterError>,
    ) {
        if (limit !in 1..MAX_LIST_LIMIT) errors += ParameterError("limit", "must be between 1 and $MAX_LIST_LIMIT")
    }

    /** The keys of an opaque cursor of two parts, or null with its error added to [errors]. */
    private fun <T> decode(
        cursor: String,
        errors: MutableList<ParameterError>,
        parse: (List<String>) -> T,
    ): T? =
        try {
            OpaqueCursor.decode(cursor, 2).let { parts -> OpaqueCursor.parse { parse(parts) } }
        } catch (exception: InvalidParameterException) {
            errors += exception.errors
            null
        }
}

private val SHORT_ID = Regex("^[0-9A-Za-z]{10}$")
