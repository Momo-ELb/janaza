-- The name format relies on the database's character classes (LC_CTYPE en_US.utf8 in postgis/postgis:18-3.6): refuse
-- to migrate a database whose locale would not see Arabic or Turkish letters as letters. The probe is "Fictif" and
-- isolated letters (alif, ba, ta; İ, Ö, Ç), not a name.
DO $$
BEGIN
    IF NOT (U&'Fictif \0627\0628\062A \0130\00D6\00C7' ~ '^[[:alpha:] ]+$') THEN
        RAISE EXCEPTION 'the database locale must classify non-ASCII letters as [[:alpha:]] (UTF-8 LC_CTYPE)';
    END IF;
END
$$;

-- Janaza announcements (C1-C6, E1, E3, N5; ADR 0003, points 2 and 4 to 6). The rules that protect a name are enforced
-- here, whatever code writes: anonymous by default, a name only with consent and only at publication, its format,
-- the prayer date bound, the deadlines (generated, never written), and nothing identifying left in a purged row.
-- No other free text than the consented name (ADR 0003, point 2).
CREATE TABLE announcement (
    id                    uuid PRIMARY KEY DEFAULT uuidv7(),
    -- 10 base62 characters from a cryptographic generator, unrelated to the id (ADR 0005, point 2).
    short_id              text NOT NULL UNIQUE CHECK (short_id ~ '^[0-9A-Za-z]{10}$'),
    -- The publishing organization, a mosque or a funeral home, and the publisher (NULL if that row disappears).
    organization_id       uuid NOT NULL,
    organization_type     text NOT NULL CHECK (organization_type IN ('MOSQUE', 'FUNERAL_HOME')),
    publisher_id          uuid REFERENCES publisher (id) ON DELETE SET NULL,
    -- The place of the prayer: a mosque.
    mosque_id             uuid NOT NULL,
    mosque_type           text NOT NULL DEFAULT 'MOSQUE' CHECK (mosque_type = 'MOSQUE'),
    -- Written by the API with the injected clock; immutable (trigger below), since the prayer date bound depends on it.
    created_at            timestamptz NOT NULL,
    -- Local date in Brussels. No prayer time is computed (N12): the prayer and an optional estimate.
    prayer_date           date NOT NULL,
    prayer                text NOT NULL CHECK (prayer IN ('FAJR', 'DHUHR', 'JUMUA', 'ASR', 'MAGHRIB', 'ISHA')),
    estimated_time        time CHECK (extract(second FROM estimated_time) = 0),
    burial_kind           text NOT NULL CHECK (burial_kind IN ('UNKNOWN', 'CEMETERY', 'REPATRIATION')),
    burial_cemetery_key   text REFERENCES cemetery (key),
    repatriation_country  text CHECK (repatriation_country ~ '^[A-Z]{2}$'),
    -- ISO 639 code in lower case, as organization.languages.
    ceremony_language     text CHECK (ceremony_language ~ '^[a-z]{2,3}$'),
    gender                text CHECK (gender IN ('MALE', 'FEMALE')),
    -- Anonymous by default (ADR 0003, point 4): deceased_display holds the consented name only; NULL means anonymous,
    -- and each client shows the formula in the reader's language from gender.
    consent_name          boolean NOT NULL DEFAULT false,
    -- Version of the consent box text the publisher saw (R18); the author and the time are in audit_log.
    consent_text_version  text CHECK (consent_text_version ~ '^[0-9]{4}-[0-9]{2}-[0-9]{2}$'),
    deceased_display      text,
    status                text NOT NULL CHECK (status IN ('DRAFT', 'PUBLISHED', 'WITHDRAWN', 'EXPIRED')),
    published_at          timestamptz,
    corrected_at          timestamptz,
    -- Written by the broadcast (M2-32): the first correction pushed.
    update_pushed_at      timestamptz,
    -- A posteriori review by the team (E1).
    reviewed_at           timestamptz,
    withdrawn_at          timestamptz,
    withdrawn_by          text CHECK (withdrawn_by IN ('PUBLISHER', 'TEAM', 'RELATIVE')),
    -- SHA-256 (hex) of the token of the family's withdrawal link (C6, R7); the token is never stored nor logged.
    withdrawal_token_hash text UNIQUE CHECK (withdrawal_token_hash ~ '^[0-9a-f]{64}$'),
    -- End of the name: midnight in Brussels at the end of the day after the prayer (ADR 0003, point 6).
    name_expires_at       timestamptz GENERATED ALWAYS AS (((prayer_date + 2)::timestamp AT TIME ZONE 'Europe/Brussels')) STORED,
    -- End of the announcement: midnight in Brussels at the start of the 7th day after the prayer (C5).
    expires_at            timestamptz GENERATED ALWAYS AS (((prayer_date + 7)::timestamp AT TIME ZONE 'Europe/Brussels')) STORED,
    purged_at             timestamptz,
    CONSTRAINT announcement_organization_fkey FOREIGN KEY (organization_id, organization_type) REFERENCES organization (id, type),
    CONSTRAINT announcement_mosque_fkey FOREIGN KEY (mosque_id, mosque_type) REFERENCES organization (id, type),
    -- No name without the consent box (C2): verified 2026-10-28 (ADR 0003, point 4).
    CONSTRAINT announcement_name_needs_consent CHECK (deceased_display IS NULL OR consent_name),
    CONSTRAINT announcement_consent_has_version CHECK (NOT consent_name OR consent_text_version IS NOT NULL),
    -- 2 to 80 characters: letters of any script, spaces, apostrophes, hyphens and periods; a letter first; no digit,
    -- hence no date of birth; no leading or trailing space.
    CONSTRAINT announcement_name_format CHECK (deceased_display IS NULL OR (
        char_length(deceased_display) BETWEEN 2 AND 80
        AND deceased_display ~ '^[[:alpha:]][[:alpha:] ''’.-]*$'
        -- glibc's [[:alpha:]] also matches the digits of other scripts (verified on the image): refuse them explicitly
        -- (ASCII, Arabic-Indic, extended Arabic-Indic, Devanagari, Bengali, full width). The API refuses any \p{N}.
        AND deceased_display !~ '[0-9٠-٩۰-۹०-९০-৯０-９]'
        AND deceased_display = btrim(deceased_display))),
    -- Within the 10 days that follow the creation, in Brussels (ADR 0003, point 5): no constraint depends on now().
    CONSTRAINT announcement_prayer_date_bound CHECK (
        prayer_date BETWEEN (created_at AT TIME ZONE 'Europe/Brussels')::date
                        AND (created_at AT TIME ZONE 'Europe/Brussels')::date + 10),
    CONSTRAINT announcement_jumua_on_friday CHECK (prayer <> 'JUMUA' OR extract(isodow FROM prayer_date) = 5),
    -- The burial details that go with the kind; a purged row has lost them.
    CONSTRAINT announcement_burial_details CHECK (CASE burial_kind
        WHEN 'CEMETERY' THEN repatriation_country IS NULL AND (burial_cemetery_key IS NOT NULL OR purged_at IS NOT NULL)
        WHEN 'REPATRIATION' THEN burial_cemetery_key IS NULL AND (repatriation_country IS NOT NULL OR purged_at IS NOT NULL)
        ELSE num_nulls(burial_cemetery_key, repatriation_country) = 2 END),
    -- Status and timestamps (ADR 0003, point 5). A withdrawn or expired row is always purged, in the same transaction.
    CONSTRAINT announcement_status_timestamps CHECK (CASE status
        WHEN 'DRAFT' THEN published_at IS NULL AND withdrawn_at IS NULL
        WHEN 'PUBLISHED' THEN published_at IS NOT NULL AND withdrawn_at IS NULL
        WHEN 'WITHDRAWN' THEN published_at IS NOT NULL AND withdrawn_at IS NOT NULL
        ELSE withdrawn_at IS NULL END),
    CONSTRAINT announcement_withdrawn_by CHECK ((withdrawn_at IS NULL) = (withdrawn_by IS NULL)),
    CONSTRAINT announcement_published_fields CHECK (
        published_at IS NOT NULL OR num_nulls(corrected_at, update_pushed_at, reviewed_at) = 3),
    CONSTRAINT announcement_purged_when_ended CHECK ((status IN ('WITHDRAWN', 'EXPIRED')) = (purged_at IS NOT NULL)),
    CONSTRAINT announcement_live_fields CHECK (
        purged_at IS NOT NULL OR (gender IS NOT NULL AND (status <> 'PUBLISHED' OR withdrawal_token_hash IS NOT NULL))),
    -- Nothing identifying in a purged row (ADR 0003, points 6 and 7; R21).
    CONSTRAINT announcement_purged_row CHECK (purged_at IS NULL OR num_nulls(
        deceased_display, gender, withdrawal_token_hash, burial_cemetery_key, repatriation_country, ceremony_language,
        estimated_time) = 7)
);

-- Foreign keys, the public feed (status, prayer date) and the hourly job (deadlines of the rows not purged).
CREATE INDEX announcement_organization_id_idx ON announcement (organization_id, prayer_date);
CREATE INDEX announcement_mosque_id_idx ON announcement (mosque_id, prayer_date);
CREATE INDEX announcement_publisher_id_idx ON announcement (publisher_id);
CREATE INDEX announcement_burial_cemetery_key_idx ON announcement (burial_cemetery_key);
CREATE INDEX announcement_live_idx ON announcement (expires_at) WHERE purged_at IS NULL;
CREATE INDEX announcement_named_idx ON announcement (name_expires_at) WHERE deceased_display IS NOT NULL;

-- Rules that a CHECK cannot express, since they compare the row before and after (ADR 0003, points 4 and 5). The
-- messages carry no value (ADR 0003, point 1).
CREATE FUNCTION announcement_update_rules() RETURNS trigger
    LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.id <> OLD.id OR NEW.short_id <> OLD.short_id OR NEW.created_at <> OLD.created_at
        OR NEW.organization_id <> OLD.organization_id THEN
        RAISE EXCEPTION 'immutable announcement column' USING ERRCODE = 'restrict_violation';
    END IF;
    IF OLD.status IN ('WITHDRAWN', 'EXPIRED') AND NEW.status <> OLD.status THEN
        RAISE EXCEPTION 'announcement status is final' USING ERRCODE = 'restrict_violation';
    END IF;
    IF OLD.purged_at IS NOT NULL AND NEW.purged_at IS DISTINCT FROM OLD.purged_at THEN
        RAISE EXCEPTION 'purged announcement' USING ERRCODE = 'restrict_violation';
    END IF;
    -- A prayer can only be postponed (ADR 0003, point 5).
    IF NEW.prayer_date < OLD.prayer_date THEN
        RAISE EXCEPTION 'prayer date can only move later' USING ERRCODE = 'restrict_violation';
    END IF;
    IF OLD.status <> 'DRAFT' THEN
        -- The proof of consent (R18): which text, when, by whom. The publisher may only become NULL, when its pseudonymous
        -- row is deleted 12 months after its purge (M2-20).
        IF NEW.consent_text_version IS DISTINCT FROM OLD.consent_text_version
            OR NEW.published_at IS DISTINCT FROM OLD.published_at THEN
            RAISE EXCEPTION 'consent proof is immutable after publication' USING ERRCODE = 'restrict_violation';
        END IF;
        IF NEW.publisher_id IS DISTINCT FROM OLD.publisher_id AND NEW.publisher_id IS NOT NULL THEN
            RAISE EXCEPTION 'publisher can only be cleared after publication' USING ERRCODE = 'restrict_violation';
        END IF;
        -- A name is added only before publication (R18): never on a published row that had none, or no longer has one.
        IF NEW.deceased_display IS NOT NULL AND OLD.deceased_display IS NULL THEN
            RAISE EXCEPTION 'name cannot be added after publication' USING ERRCODE = 'restrict_violation';
        END IF;
        IF NEW.consent_name AND NOT OLD.consent_name THEN
            RAISE EXCEPTION 'consent cannot be given after publication' USING ERRCODE = 'restrict_violation';
        END IF;
    END IF;
    RETURN NEW;
END
$$;

CREATE TRIGGER announcement_update_rules BEFORE UPDATE ON announcement
    FOR EACH ROW EXECUTE FUNCTION announcement_update_rules();

-- Reports on an announcement (M2-14, S10 of docs/legal/m2-14-signalements.md): the foreign key announced by V6,
-- validated. An orphan row, possible only through manual SQL, makes this migration fail, as intended.
ALTER TABLE report
    ADD CONSTRAINT report_announcement_id_fkey FOREIGN KEY (announcement_id) REFERENCES announcement (id) ON DELETE CASCADE;

-- The deadline of a report on an announcement (ADR 0003, points 2 and 7, "report"): its comment never outlives the
-- announcement. M2-19 writes the announcement's expires_at; a postponement makes the announcement live longer and keeps
-- the report's shorter deadline, which is safe (S10). A CHECK cannot read another table: a trigger refuses a later
-- deadline, under the name of a constraint so that the code can translate it, and without any value in its message.
CREATE FUNCTION report_announcement_deadline() RETURNS trigger
    LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.announcement_id IS NOT NULL AND NEW.expires_at > (SELECT expires_at FROM announcement WHERE id = NEW.announcement_id) THEN
        RAISE EXCEPTION 'report deadline after the announcement deadline'
            USING ERRCODE = 'check_violation', CONSTRAINT = 'report_announcement_deadline';
    END IF;
    RETURN NEW;
END
$$;

CREATE TRIGGER report_announcement_deadline BEFORE INSERT OR UPDATE OF announcement_id, expires_at ON report
    FOR EACH ROW EXECUTE FUNCTION report_announcement_deadline();
