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

    /** A correction of the publisher or the team (C5; M2-18 spec, section 3): one event per [kind] that one PATCH made. */
    data class Updated(
        override val announcementId: UUID,
        val kind: UpdateKind,
    ) : AnnouncementEvent

    /** The name was erased before its end: by the publisher, the team or a NAME_WITHOUT_CONSENT report (ADR 0003, point 4). */
    data class Anonymised(
        override val announcementId: UUID,
    ) : AnnouncementEvent

    /** Withdrawn by the publisher, the team or a relative through the secret link (C6), and purged at once. */
    data class Withdrawn(
        override val announcementId: UUID,
    ) : AnnouncementEvent
}

/** What a correction changed (M2-18 spec, section 3), which tells the broadcast of M2-32 whether to push it. */
enum class UpdateKind {
    /** The prayer is later: always pushed. */
    POSTPONEMENT,

    /** The time, the prayer, the places, the language or the gender: the first one is pushed. */
    CORRECTION,

    /** The spelling of the name: never pushed, since a notification never holds the name (ADR 0004, point 5). */
    NAME_SPELLING,
}
