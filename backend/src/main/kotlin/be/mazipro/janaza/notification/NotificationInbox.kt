package be.mazipro.janaza.notification

import be.mazipro.janaza.account.AccountRepository
import be.mazipro.janaza.announcement.AnnouncementStatus
import be.mazipro.janaza.announcement.AnnouncementSummaryRecord
import be.mazipro.janaza.announcement.Prayer
import be.mazipro.janaza.announcement.rules.AnnouncementViews
import be.mazipro.janaza.announcement.view.AnnouncementSummary
import be.mazipro.janaza.api.CursorPagination
import be.mazipro.janaza.api.ForbiddenException
import be.mazipro.janaza.api.InvalidParameterException
import be.mazipro.janaza.api.NotFoundException
import be.mazipro.janaza.api.OpaqueCursor
import be.mazipro.janaza.api.ParameterError
import be.mazipro.janaza.publisher.PublisherRepository
import be.mazipro.janaza.security.FirebaseUid
import io.swagger.v3.oas.annotations.media.Schema
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Repository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.sql.ResultSet
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

// The internal notifications as the team and the publishers read them (M2-21 spec, section 8): identifiers only, never a
// name, a comment nor any free text. The portal and the admin open the announcement for the rest.

/** The detail of the 404 of a notification unknown, or of another audience or organization. */
const val NOTIFICATION_NOT_FOUND = "No notification has this id"

@Schema(description = "A notification to the publishers of the organization that published the announcement: never a name nor a comment")
data class NotificationView(
    val id: UUID,
    val kind: InternalNotificationKind,
    val createdAt: Instant,
    @Schema(description = "When it was marked read; null while unread")
    val readAt: Instant?,
    val announcement: AnnouncementSummary,
)

@Schema(description = "A notification to the team: never a name nor a comment; open the report and the announcement for the rest")
data class TeamNotificationView(
    val id: UUID,
    val kind: InternalNotificationKind,
    val createdAt: Instant,
    @Schema(description = "When it was marked read; null while unread")
    val readAt: Instant?,
    val announcement: AnnouncementSummary,
    @Schema(description = "The report it is about, with NAME_MASKED and ANNOUNCEMENT_REPORTED only")
    val reportId: UUID?,
)

/** Response of GET /api/v1/publisher/notifications. */
data class NotificationPage(
    val data: List<NotificationView>,
    val pagination: CursorPagination,
)

/** Response of GET /api/v1/admin/notifications. */
data class TeamNotificationPage(
    val data: List<TeamNotificationView>,
    val pagination: CursorPagination,
)

/** A notification as stored (V11), with what it says of its announcement. */
data class NotificationRow(
    val id: UUID,
    val kind: InternalNotificationKind,
    val createdAt: Instant,
    val readAt: Instant?,
    val reportId: UUID?,
    val announcement: AnnouncementSummaryRecord,
)

/**
 * Whose notifications: the team's, or those of the organizations an account is an active publisher of, written for
 * announcement.organization_id, never for mosque_id (P6).
 */
sealed interface Inbox {
    data object Team : Inbox

    data class Organizations(
        val ids: List<UUID>,
    ) : Inbox
}

/** The reads of internal_notification and the mark "read" (V11); the notifications are written by InternalNotifications. */
@Repository
class NotificationInboxRepository(
    private val jdbc: JdbcClient,
) {
    /** A page of [limit] notifications of [inbox], unread or read only if [unread] says so, newest first, after [after]. */
    fun page(
        inbox: Inbox,
        unread: Boolean?,
        after: Pair<Instant, UUID>?,
        limit: Int,
    ): List<NotificationRow> =
        jdbc
            .sql(
                """
                SELECT n.id, n.kind, n.created_at, n.read_at, n.report_id, a.id AS announcement_id, a.short_id, a.mosque_id,
                       m.name AS mosque_name, a.prayer_date, a.prayer, a.status
                FROM internal_notification n
                JOIN announcement a ON a.id = n.announcement_id
                JOIN organization m ON m.id = a.mosque_id
                WHERE $SCOPE
                  AND (CAST(:unread AS boolean) IS NULL OR CAST(:unread AS boolean) = (n.read_at IS NULL))
                  AND (CAST(:afterCreatedAt AS timestamptz) IS NULL
                       OR (n.created_at, n.id) < (CAST(:afterCreatedAt AS timestamptz), CAST(:afterId AS uuid)))
                ORDER BY n.created_at DESC, n.id DESC
                LIMIT :limit
                """,
            ).param("team", inbox is Inbox.Team)
            .param("organizations", organizations(inbox))
            .param("unread", unread)
            .param("afterCreatedAt", after?.first?.atOffset(ZoneOffset.UTC))
            .param("afterId", after?.second)
            .param("limit", limit)
            .query { rs, _ -> row(rs) }
            .list()

    /**
     * Marks the notification [id] of [inbox] read at [now] if it is not yet (never before its creation, which a test clock
     * could put after now); false when it is unknown or of another inbox.
     */
    fun markRead(
        inbox: Inbox,
        id: UUID,
        now: Instant,
    ): Boolean {
        jdbc
            .sql(
                """
                UPDATE internal_notification n SET read_at = GREATEST(CAST(:now AS timestamptz), n.created_at)
                WHERE n.id = :id AND $SCOPE AND n.read_at IS NULL
                """,
            ).param("id", id)
            .param("team", inbox is Inbox.Team)
            .param("organizations", organizations(inbox))
            .param("now", now.atOffset(ZoneOffset.UTC))
            .update()
        return jdbc
            .sql("SELECT EXISTS (SELECT 1 FROM internal_notification n WHERE n.id = :id AND $SCOPE)")
            .param("id", id)
            .param("team", inbox is Inbox.Team)
            .param("organizations", organizations(inbox))
            .query { rs, _ -> rs.getBoolean(1) }
            .single()
    }

    private fun organizations(inbox: Inbox): String =
        when (inbox) {
            Inbox.Team -> "{}"
            is Inbox.Organizations -> inbox.ids.joinToString(",", "{", "}")
        }

    private fun row(rs: ResultSet): NotificationRow =
        NotificationRow(
            id = rs.getObject("id", UUID::class.java),
            kind = InternalNotificationKind.valueOf(rs.getString("kind")),
            createdAt = rs.getObject("created_at", OffsetDateTime::class.java).toInstant(),
            readAt = rs.getObject("read_at", OffsetDateTime::class.java)?.toInstant(),
            reportId = rs.getObject("report_id", UUID::class.java),
            announcement =
                AnnouncementSummaryRecord(
                    id = rs.getObject("announcement_id", UUID::class.java),
                    shortId = rs.getString("short_id"),
                    mosqueId = rs.getObject("mosque_id", UUID::class.java),
                    mosqueName = rs.getString("mosque_name"),
                    prayerDate = rs.getObject("prayer_date", LocalDate::class.java),
                    prayer = Prayer.valueOf(rs.getString("prayer")),
                    status = AnnouncementStatus.valueOf(rs.getString("status")),
                ),
        )
}

/** The notifications of an inbox: the team's (:team true), or those of the organizations of :organizations (a uuid[]). */
private const val SCOPE =
    "((CAST(:team AS boolean) AND n.audience = 'TEAM') " +
        "OR (NOT CAST(:team AS boolean) AND n.audience = 'ORGANIZATION' AND n.organization_id = ANY (CAST(:organizations AS uuid[]))))"

private const val MAX_LIMIT = 100

/**
 * The internal notifications as the team and the publishers read them (M2-21 spec, section 8). A publisher reads those of
 * the organizations it is an active publisher of; a notification of another audience or organization answers 404.
 */
@Service
class NotificationInboxService(
    private val accounts: AccountRepository,
    private val publishers: PublisherRepository,
    private val notifications: NotificationInboxRepository,
    private val clock: Clock,
) {
    /** A page of the team's notifications, with the report they are about. */
    @Transactional
    fun team(
        uid: FirebaseUid,
        unread: Boolean?,
        limit: Int,
        cursor: String?,
    ): TeamNotificationPage {
        account(uid, clock.instant())
        val (rows, next) = page(Inbox.Team, unread, limit, cursor)
        val data =
            rows.map {
                TeamNotificationView(it.id, it.kind, it.createdAt, it.readAt, AnnouncementViews.summary(it.announcement), it.reportId)
            }
        return TeamNotificationPage(data, CursorPagination(next, next != null))
    }

    /** A page of the notifications of the organizations of the account. */
    @Transactional
    fun publisher(
        uid: FirebaseUid,
        unread: Boolean?,
        limit: Int,
        cursor: String?,
    ): NotificationPage {
        val (rows, next) = page(organizationsOf(uid), unread, limit, cursor)
        val data = rows.map { NotificationView(it.id, it.kind, it.createdAt, it.readAt, AnnouncementViews.summary(it.announcement)) }
        return NotificationPage(data, CursorPagination(next, next != null))
    }

    /** Marks a notification of the team read; 404 when unknown or of an organization. */
    @Transactional
    fun markTeamRead(
        uid: FirebaseUid,
        id: UUID,
    ) {
        val now = clock.instant()
        account(uid, now)
        if (!notifications.markRead(Inbox.Team, id, now)) throw NotFoundException(NOTIFICATION_NOT_FOUND)
    }

    /** Marks a notification of the organizations of the account read; 404 when unknown or of another audience (P6). */
    @Transactional
    fun markPublisherRead(
        uid: FirebaseUid,
        id: UUID,
    ) {
        if (!notifications.markRead(organizationsOf(uid), id, clock.instant())) throw NotFoundException(NOTIFICATION_NOT_FOUND)
    }

    private fun page(
        inbox: Inbox,
        unread: Boolean?,
        limit: Int,
        cursor: String?,
    ): Pair<List<NotificationRow>, String?> {
        val errors = mutableListOf<ParameterError>()
        if (limit !in 1..MAX_LIMIT) errors += ParameterError("limit", "must be between 1 and $MAX_LIMIT")
        val after =
            cursor?.let {
                try {
                    val (createdAt, id) = OpaqueCursor.decode(it, 2)
                    OpaqueCursor.parse { Instant.parse(createdAt) to UUID.fromString(id) }
                } catch (exception: InvalidParameterException) {
                    errors += exception.errors
                    null
                }
            }
        if (errors.isNotEmpty()) throw InvalidParameterException(errors)
        val rows = notifications.page(inbox, unread, after, limit + 1)
        val page = rows.take(limit)
        val next = if (rows.size > limit) page.last().let { OpaqueCursor.encode(it.createdAt, it.id) } else null
        return page to next
    }

    /** The organizations the account [uid] is an active publisher of. */
    private fun organizationsOf(uid: FirebaseUid): Inbox.Organizations {
        val now = clock.instant()
        val accountId = account(uid, now)
        return Inbox.Organizations(publishers.activeOf(accountId, now).map { it.organization.id })
    }

    /** The account of [uid]: its role was read in the database before the controller. */
    private fun account(
        uid: FirebaseUid,
        now: Instant,
    ): UUID = accounts.lock(uid, now) ?: throw ForbiddenException()
}
