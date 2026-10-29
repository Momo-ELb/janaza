-- Error reports (B6) on a directory entry, and later on an announcement (C6, ADR 0003). Anonymous, as in StageKamp:
-- no IP address, user agent, account or device is stored. The comment is free text that may hold a name: it is set
-- to NULL at expires_at by the hourly job (M2-20), and the row is deleted 12 months after its creation (ADR 0003, point 7).
CREATE TABLE report (
    id              uuid PRIMARY KEY DEFAULT uuidv7(),
    organization_id uuid REFERENCES organization (id) ON DELETE CASCADE,
    cemetery_key    text REFERENCES cemetery (key) ON DELETE CASCADE,
    -- Foreign key to announcement added with that table (M2-16).
    announcement_id uuid,
    type            text NOT NULL CHECK (type IN ('WRONG_INFO', 'CLOSED', 'WRONG_CONTACT', 'OTHER',
                                                  'WITHDRAWAL_REQUEST', 'NAME_WITHOUT_CONSENT', 'FALSE_ANNOUNCEMENT')),
    -- Trimmed by the API; a blank comment is stored as NULL.
    comment         text CHECK (char_length(comment) <= 500 AND btrim(comment) <> ''),
    status          text NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING', 'ACCEPTED', 'REJECTED')),
    created_at      timestamptz NOT NULL,
    reviewed_at     timestamptz,
    -- Directory entry: created_at + 90 days. Announcement: the announcement's expires_at (M2-16).
    expires_at      timestamptz NOT NULL,
    purged_at       timestamptz,
    CONSTRAINT report_one_target CHECK (num_nonnulls(organization_id, cemetery_key, announcement_id) = 1),
    CONSTRAINT report_type_of_target CHECK (CASE WHEN announcement_id IS NULL
        THEN type IN ('WRONG_INFO', 'CLOSED', 'WRONG_CONTACT', 'OTHER')
        ELSE type IN ('WITHDRAWAL_REQUEST', 'NAME_WITHOUT_CONSENT', 'FALSE_ANNOUNCEMENT', 'WRONG_INFO') END),
    CONSTRAINT report_reviewed_when_decided CHECK ((status = 'PENDING') = (reviewed_at IS NULL)),
    CONSTRAINT report_expires_after_creation CHECK (expires_at > created_at),
    CONSTRAINT report_purged_without_comment CHECK (purged_at IS NULL OR comment IS NULL)
);

-- Foreign keys only: the moderation queue's indexes come with its queries (M2-28).
CREATE INDEX report_organization_id_idx ON report (organization_id);
CREATE INDEX report_cemetery_key_idx ON report (cemetery_key);
CREATE INDEX report_announcement_id_idx ON report (announcement_id);
