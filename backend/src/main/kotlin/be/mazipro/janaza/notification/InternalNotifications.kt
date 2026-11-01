package be.mazipro.janaza.notification

import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID

/** What happened (V11; M2-18 and M2-19 spec, section 8.3). */
enum class InternalNotificationKind {
    /** Withdrawn by a relative through the secret link, or by the team. */
    ANNOUNCEMENT_WITHDRAWN,

    /** Made anonymous by the team. */
    ANNOUNCEMENT_ANONYMISED,

    /** A NAME_WITHOUT_CONSENT report masked the name at once (ADR 0003, point 4). */
    NAME_MASKED,

    /** Any other report on an announcement, WITHDRAWAL_REQUEST included (N9). */
    ANNOUNCEMENT_REPORTED,
}

/** Who reads a notification: the team, or the publishers of the organization that published the announcement (P6). */
sealed interface NotificationAudience {
    val name: String
    val organizationId: UUID?

    data object Team : NotificationAudience {
        override val name: String get() = "TEAM"
        override val organizationId: UUID? get() = null
    }

    /** The organization of announcement.organization_id, never of its mosque_id (privacy review of the sprint 3 specs, P6). */
    data class Organization(
        override val organizationId: UUID,
    ) : NotificationAudience {
        override val name: String get() = "ORGANIZATION"
    }
}

/**
 * The only writer of internal_notification (V11; M2-18 and M2-19 spec, section 8): identifiers only, never a name, a
 * comment nor any free text (ADR 0003, pre-mortem 1). It runs in the transaction of the action it records, so that an
 * action and its notifications are written together or not at all. The portal and the admin read them (M2-21); the
 * e-mails of M2-33 will be sent from them.
 */
@Component
class InternalNotifications(
    private val jdbc: JdbcClient,
) {
    /** Records [kind] on [announcementId] (and [reportId], for a report) for each of [audiences], at [createdAt]. */
    fun record(
        kind: InternalNotificationKind,
        announcementId: UUID,
        reportId: UUID?,
        audiences: List<NotificationAudience>,
        createdAt: Instant,
    ) {
        audiences.forEach { audience ->
            jdbc
                .sql(
                    """
                    INSERT INTO internal_notification (audience, organization_id, kind, announcement_id, report_id, created_at)
                    VALUES (:audience, :organizationId, :kind, :announcementId, :reportId, :createdAt)
                    """,
                ).param("audience", audience.name)
                .param("organizationId", audience.organizationId)
                .param("kind", kind.name)
                .param("announcementId", announcementId)
                .param("reportId", reportId)
                .param("createdAt", createdAt.atOffset(ZoneOffset.UTC))
                .update()
        }
    }
}
