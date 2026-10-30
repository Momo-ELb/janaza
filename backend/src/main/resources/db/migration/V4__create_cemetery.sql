-- Cemeteries with a Muslim or multi-faith plot (B1, N10), imported from content/directory/cemeteries/ (ADR 0006).
-- Keyed by the file key: announcements (burial_cemetery_key) and reports refer to it. No person's name.
-- The region is the commune's. A condition that no source publishes is UNKNOWN ("ask the manager").
CREATE TABLE cemetery (
    key                text PRIMARY KEY CHECK (key ~ '^[a-z0-9]+(-[a-z0-9]+)*$' AND char_length(key) <= 60),
    revision           integer NOT NULL CHECK (revision >= 1),
    name               text NOT NULL CHECK (btrim(name) <> '' AND char_length(name) <= 200),
    name_nl            text CHECK (btrim(name_nl) <> '' AND char_length(name_nl) <= 200),
    commune_nis        text NOT NULL REFERENCES commune (nis_code),
    -- The managing commune or intercommunale: an organization imported from content/directory/authorities/.
    manager_key        text NOT NULL REFERENCES organization (content_key),
    status             text NOT NULL CHECK (status IN ('EXISTING', 'PLANNED')),
    plot_type          text NOT NULL CHECK (plot_type IN ('MUSLIM', 'MULTIFAITH')),
    address            text CHECK (btrim(address) <> '' AND char_length(address) <= 300),
    location           geography(Point, 4326),
    residents          text NOT NULL CHECK (residents IN ('RESIDENTS_ONLY', 'OPEN', 'UNKNOWN')),
    -- Communes whose residents are accepted for sure.
    resident_communes  text[] NOT NULL DEFAULT '{}' CHECK (array_to_string(resident_communes, ',') ~ '^([0-9]{5}(,|$))*$'),
    concession         text NOT NULL CHECK (concession IN ('REQUIRED', 'NOT_REQUIRED', 'UNKNOWN')),
    -- Bodies of the concession offered ("3 corps" in Anderlecht: one concession for three bodies, not three concessions).
    concession_bodies  smallint CHECK (concession_bodies BETWEEN 1 AND 10),
    concession_years   smallint[] NOT NULL DEFAULT '{}' CHECK (0 < ALL (concession_years) AND 100 > ALL (concession_years)),
    shroud             text NOT NULL CHECK (shroud IN ('ALLOWED', 'NOT_ALLOWED', 'UNKNOWN')),
    orientation        text NOT NULL CHECK (orientation IN ('QIBLA', 'OTHER', 'UNKNOWN')),
    -- Available places, only when a source publishes them, with their own source and date (ADR 0003).
    places_available   integer CHECK (places_available >= 0),
    places_sources     jsonb CHECK (jsonb_typeof(places_sources) = 'array'),
    places_verified_at date,
    phones             jsonb NOT NULL DEFAULT '[]' CHECK (jsonb_typeof(phones) = 'array'),
    email              text CHECK (email ~ '^[^@\s]+@[^@\s]+\.[a-z]{2,}$' AND char_length(email) <= 254),
    website            text CHECK (website ~ '^https://' AND char_length(website) <= 2000),
    -- Localized note, as in the YAML ({fr, nl, ar, tr}).
    note               jsonb CHECK (jsonb_typeof(note) = 'object'),
    sources            jsonb NOT NULL CHECK (CASE WHEN jsonb_typeof(sources) = 'array' THEN jsonb_array_length(sources) >= 1 ELSE false END),
    verified_at        date NOT NULL,
    imported_at        timestamptz NOT NULL,
    withdrawn_at       timestamptz,
    CONSTRAINT cemetery_existing_located CHECK (status = 'PLANNED' OR location IS NOT NULL),
    CONSTRAINT cemetery_places_sourced CHECK (num_nulls(places_available, places_sources, places_verified_at) IN (0, 3)),
    CONSTRAINT cemetery_residents_only_communes CHECK (residents <> 'RESIDENTS_ONLY' OR cardinality(resident_communes) > 0)
);

CREATE INDEX cemetery_commune_nis_idx ON cemetery (commune_nis);
CREATE INDEX cemetery_manager_key_idx ON cemetery (manager_key);
