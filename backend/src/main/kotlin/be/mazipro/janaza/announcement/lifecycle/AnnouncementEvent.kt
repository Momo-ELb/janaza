package be.mazipro.janaza.announcement.lifecycle

import java.util.UUID

/**
 * What happened to an announcement, published by [AnnouncementTransitions] in the transaction of the change (M2-17 spec,
 * section 8): the seam where the broadcast (M2-32) and the replay file (M2-38) will listen, after the commit. Nothing
 * listens yet, and nothing is broadcast (ADR 0004, point 1). An event carries the id of the announcement only.
 *
 * M2-18 and M2-19 add Updated (correction, postponement, spelling of the name), Anonymised and Withdrawn. The end of the
 * name and the expiry have no event: the app applies the deadlines itself (ADR 0004, point 11).
 */
sealed interface AnnouncementEvent {
    val announcementId: UUID

    /** A new announcement is published (C1, E1). */
    data class Published(
        override val announcementId: UUID,
    ) : AnnouncementEvent
}
