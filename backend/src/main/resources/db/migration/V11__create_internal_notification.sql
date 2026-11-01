-- Internal notifications to the team and to the publishers of an organization (C6, N9; ADR 0003, pre-mortem 1): a
-- withdrawal by a relative or by the team, a name masked by a report, an anonymisation by the team, a report on an
-- announcement. Identifiers only: the mosque and the date are read from the announcement, which keeps them after its
-- purge (private log). Never a name nor a report comment. Read in the portal and the admin (M2-21, M2-26, M2-28),
-- e-mailed later (M2-33). Deleted 90 days after their creation by the hourly job (M2-20), or with their announcement.
CREATE TABLE internal_notification (
    id              uuid PRIMARY KEY DEFAULT uuidv7(),
    audience        text NOT NULL CHECK (audience IN ('TEAM', 'ORGANIZATION')),
    organization_id uuid REFERENCES organization (id) ON DELETE CASCADE,
    kind            text NOT NULL CHECK (kind IN ('ANNOUNCEMENT_WITHDRAWN', 'ANNOUNCEMENT_ANONYMISED', 'NAME_MASKED',
                                                  'ANNOUNCEMENT_REPORTED')),
    announcement_id uuid NOT NULL REFERENCES announcement (id) ON DELETE CASCADE,
    report_id       uuid REFERENCES report (id) ON DELETE CASCADE,
    created_at      timestamptz NOT NULL,
    read_at         timestamptz,
    CONSTRAINT internal_notification_audience CHECK ((audience = 'ORGANIZATION') = (organization_id IS NOT NULL)),
    CONSTRAINT internal_notification_report CHECK ((kind IN ('NAME_MASKED', 'ANNOUNCEMENT_REPORTED')) = (report_id IS NOT NULL)),
    CONSTRAINT internal_notification_read_after_creation CHECK (read_at IS NULL OR read_at >= created_at)
);

CREATE INDEX internal_notification_inbox_idx ON internal_notification (audience, organization_id, created_at);
CREATE INDEX internal_notification_announcement_id_idx ON internal_notification (announcement_id);
CREATE INDEX internal_notification_report_id_idx ON internal_notification (report_id);
