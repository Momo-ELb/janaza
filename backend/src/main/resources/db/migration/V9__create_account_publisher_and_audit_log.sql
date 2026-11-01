-- Accounts (ADR 0003, point 2), ported from StageKamp V10 and V11 (ADR 0001): created on the first authenticated
-- request, keyed by the Firebase UID. No name and, in this version, no e-mail address: the e-mail of a publisher or an
-- admin arrives with its first use (M2-33), the subscriber settings and the article 9 consent with the subscriptions
-- (M2-31). The row is deleted, not purged (ADR 0003, point 7, exception R23).
CREATE TABLE account (
    id             uuid PRIMARY KEY DEFAULT uuidv7(),
    firebase_uid   text NOT NULL UNIQUE CHECK (char_length(firebase_uid) BETWEEN 1 AND 128),
    -- Language of the portal and, later, of the notifications and e-mails.
    language       text NOT NULL DEFAULT 'FR' CHECK (language IN ('FR', 'NL', 'AR', 'TR')),
    -- The team (ADR 0003, point 3): set by the server command only (AdminCommand), never by the API.
    is_admin       boolean NOT NULL DEFAULT false,
    -- Last day (Europe/Brussels) of an authenticated request, written at most once a day (StageKamp V11).
    last_active_on date NOT NULL,
    -- Written by the API with the injected clock, like every instant of the announcement flow (driven clock in e2e).
    created_at     timestamptz NOT NULL,
    updated_at     timestamptz NOT NULL
);

-- The admin who verified a mosque or a funeral home (E2): announced by V3, now that account exists.
ALTER TABLE organization
    ADD CONSTRAINT organization_verified_by_fkey FOREIGN KEY (verified_by) REFERENCES account (id) ON DELETE SET NULL;

-- A verified person who publishes for a mosque or a funeral home (D2, E1, N7; ADR 0003, points 2 and 3). One row per
-- person and organization, a revoked one aside. The reference person's name and phone are the only personal data: set to NULL with
-- purged_at at the revocation, at the end of the verification (expires_at), when the account is deleted, or 30 days
-- after an invitation that was never redeemed (M2-20). The pseudonymous row stays for the audit and the private log, and
-- is deleted 12 months after purged_at (M2-20; privacy review P3): no foreign key may block that deletion.
CREATE TABLE publisher (
    id                     uuid PRIMARY KEY DEFAULT uuidv7(),
    organization_id        uuid NOT NULL,
    organization_type      text NOT NULL CHECK (organization_type IN ('MOSQUE', 'FUNERAL_HOME')),
    -- Linked when the person redeems the invitation code; NULL before, and after the deletion of the account.
    account_id             uuid REFERENCES account (id) ON DELETE SET NULL,
    reference_name         text CHECK (btrim(reference_name) = reference_name AND char_length(reference_name) BETWEEN 2 AND 100),
    -- E.164, as the phones of the directory.
    reference_phone        text CHECK (reference_phone ~ '^\+[1-9][0-9]{7,14}$'),
    verification_method    text NOT NULL CHECK (verification_method IN ('PHONE_CALL', 'DOCUMENT', 'IN_PERSON')),
    -- The organization's public reference, never an identity document (R19), and no free text (privacy review of the
    -- sprint 3 specs, P3): its enterprise number at the Banque-Carrefour des Entreprises, or the numac of its statutes in
    -- the Moniteur belge. Ten digits in both cases, so that neither a name nor a national register number (11 digits) fits.
    verification_kind      text NOT NULL CHECK (verification_kind IN ('BCE', 'MONITEUR')),
    verification_number    text NOT NULL CHECK (verification_number ~ '^[0-9]{10}$'),
    verified_at            timestamptz NOT NULL,
    verified_by            uuid REFERENCES account (id) ON DELETE SET NULL,
    -- SHA-256 (hex) of the one-time invitation code read to the person during the verification call; the code itself
    -- is never stored nor logged. Cleared when redeemed.
    invitation_code_hash   text UNIQUE CHECK (invitation_code_hash ~ '^[0-9a-f]{64}$'),
    invitation_expires_at  timestamptz,
    -- E1: the test announcement made with the team (test mode writes no announcement), then the team's confirmation.
    test_announcement_at   timestamptz,
    trusted_at             timestamptz,
    -- verified_at + 12 months, written by the API (a timestamptz + interval is not immutable, so not generated).
    expires_at             timestamptz NOT NULL,
    revoked_at             timestamptz,
    purged_at              timestamptz,
    created_at             timestamptz NOT NULL,
    CONSTRAINT publisher_organization_fkey FOREIGN KEY (organization_id, organization_type) REFERENCES organization (id, type),
    CONSTRAINT publisher_trusted_after_test CHECK (trusted_at IS NULL OR test_announcement_at IS NOT NULL),
    CONSTRAINT publisher_invitation_pair CHECK ((invitation_code_hash IS NULL) = (invitation_expires_at IS NULL)),
    CONSTRAINT publisher_invitation_not_linked CHECK (invitation_code_hash IS NULL OR account_id IS NULL),
    CONSTRAINT publisher_expires_after_verification CHECK (expires_at > verified_at),
    CONSTRAINT publisher_reference_until_purge CHECK (
        CASE WHEN purged_at IS NULL THEN reference_name IS NOT NULL AND reference_phone IS NOT NULL
             ELSE num_nulls(reference_name, reference_phone, invitation_code_hash) = 3 END)
);

CREATE INDEX publisher_account_id_idx ON publisher (account_id);
-- An account is linked once per organization among the rows not revoked: a person whose row was revoked can be verified
-- again with the same account, on a new row that needs its own test announcement before the team's confirmation.
CREATE UNIQUE INDEX publisher_account_once_per_organization ON publisher (organization_id, account_id) WHERE revoked_at IS NULL;

-- Audit trail (E3; ADR 0003, point 8): who did what to which target, and the NAMES of the fields changed, never their
-- values. Never a deceased's name, an e-mail, a token, a comment or an IP address. Append-only; deleted after 12 months
-- by the hourly job (M2-20).
CREATE TABLE audit_log (
    id             uuid PRIMARY KEY DEFAULT uuidv7(),
    occurred_at    timestamptz NOT NULL,
    actor_kind     text NOT NULL CHECK (actor_kind IN ('ACCOUNT', 'PUBLISHER', 'RELATIVE_LINK', 'PUBLIC_REPORT', 'SYSTEM')),
    -- No foreign key: the actor may be deleted. ACCOUNT: account id (the team). PUBLISHER: publisher id, which survives
    -- the deletion of the account. PUBLIC_REPORT: report id. RELATIVE_LINK and SYSTEM: none.
    actor_id       uuid,
    -- A closed list (privacy review P8): the actions of ADR 0003, point 8, through M2-21. A task that adds an action adds
    -- it here by a migration, and to the Kotlin enumeration AuditAction, the only way the code writes one.
    action         text NOT NULL CHECK (action IN (
        'PUBLISHER_CREATED', 'PUBLISHER_INVITATION_RENEWED', 'PUBLISHER_LINKED', 'PUBLISHER_TEST_ANNOUNCEMENT',
        'PUBLISHER_TRUSTED', 'PUBLISHER_REVOKED', 'PUBLISHER_PURGED', 'PUBLISHER_DELETED', 'ADMIN_GRANTED', 'ADMIN_REVOKED',
        'ANNOUNCEMENT_PUBLISHED', 'ANNOUNCEMENT_CORRECTED', 'ANNOUNCEMENT_POSTPONED', 'ANNOUNCEMENT_REVIEWED',
        'ANNOUNCEMENT_ANONYMISED', 'ANNOUNCEMENT_WITHDRAWN', 'ANNOUNCEMENT_EXPIRED', 'ANNOUNCEMENT_DELETED',
        'WITHDRAWAL_LINK_REGENERATED', 'REPORT_DECIDED', 'REPORT_COMMENT_ERASED')),
    target_kind    text NOT NULL CHECK (target_kind IN ('ACCOUNT', 'PUBLISHER', 'ANNOUNCEMENT', 'REPORT', 'ORGANIZATION')),
    target_id      uuid NOT NULL,
    -- Column names of the target's table, from a Kotlin allow-list per target (AuditField); this pattern is the net.
    changed_fields text[] NOT NULL DEFAULT '{}' CHECK (text_array_matches(changed_fields, '^[a-z][a-z_]{0,62}$')),
    CONSTRAINT audit_log_actor_id CHECK ((actor_kind IN ('ACCOUNT', 'PUBLISHER', 'PUBLIC_REPORT')) = (actor_id IS NOT NULL))
);

CREATE INDEX audit_log_target_idx ON audit_log (target_kind, target_id);
CREATE INDEX audit_log_occurred_at_idx ON audit_log (occurred_at);

-- Append-only (ADR 0003, point 8): no UPDATE, and no DELETE of a row younger than 12 months by the database's clock.
-- The messages carry no value.
CREATE FUNCTION audit_log_append_only() RETURNS trigger
    LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP = 'UPDATE' THEN
        RAISE EXCEPTION 'audit_log is append-only' USING ERRCODE = 'restrict_violation';
    END IF;
    IF OLD.occurred_at > now() - interval '12 months' THEN
        RAISE EXCEPTION 'audit_log rows are kept 12 months' USING ERRCODE = 'restrict_violation';
    END IF;
    RETURN OLD;
END
$$;

CREATE TRIGGER audit_log_append_only BEFORE UPDATE OR DELETE ON audit_log
    FOR EACH ROW EXECUTE FUNCTION audit_log_append_only();
