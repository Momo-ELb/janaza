-- Organizations of the directory (B2-B4, ADR 0003): mosques and funeral homes entered in the back office (BACKOFFICE),
-- communes, intercommunales and consulates imported from content/directory/ (CONTENT, ADR 0006).
-- Professional contacts only (N7): no person's name, hence no expires_at / purged_at (ADR 0003, point 7, exception
-- for the professional contacts of the directory).
CREATE TABLE organization (
    id                     uuid PRIMARY KEY DEFAULT uuidv7(),
    type                   text NOT NULL CHECK (type IN ('MOSQUE', 'FUNERAL_HOME', 'COMMUNE', 'INTERCOMMUNALE', 'CONSULATE')),
    managed_by             text NOT NULL CHECK (managed_by IN ('BACKOFFICE', 'CONTENT')),
    -- CONTENT only: the file key in content/directory/ and its revision, incremented by each import that changes the file.
    content_key            text UNIQUE CHECK (content_key ~ '^[a-z0-9]+(-[a-z0-9]+)*$' AND char_length(content_key) <= 60),
    content_revision       integer CHECK (content_revision >= 1),
    -- Official names, not translated (ADR 0008, amendment of 2026-10-29).
    name                   text NOT NULL CHECK (btrim(name) <> '' AND char_length(name) <= 200),
    name_nl                text CHECK (btrim(name_nl) <> '' AND char_length(name_nl) <= 200),
    address                text NOT NULL CHECK (btrim(address) <> '' AND char_length(address) <= 300),
    -- Null when the commune is not in the commune table (a consulate in Antwerp or Liège).
    commune_nis            text REFERENCES commune (nis_code),
    region                 text NOT NULL CHECK (region IN ('BRUSSELS', 'WALLONIA', 'FLANDERS')),
    location               geography(Point, 4326) NOT NULL,
    -- ISO 639 codes in lower case: preaching languages of a mosque (B2), languages spoken elsewhere.
    languages              text[] NOT NULL DEFAULT '{}' CHECK (array_to_string(languages, ',') ~ '^([a-z]{2,3}(,|$))*$'),
    -- [{number, label, always_open?, hours?, time_zone?}], as in content/schema/common.schema.json#/$defs/phone.
    phones                 jsonb NOT NULL DEFAULT '[]' CHECK (jsonb_typeof(phones) = 'array'),
    email                  text CHECK (email ~ '^[^@\s]+@[^@\s]+\.[a-z]{2,}$' AND char_length(email) <= 254),
    website                text CHECK (website ~ '^https://' AND char_length(website) <= 2000),
    -- At least one number reachable 24/7 (B3 "garde 24/7", A5 "pompes funèbres de garde").
    on_call                boolean NOT NULL DEFAULT false,
    -- Mosques only (B2): null when unknown.
    washing_room           boolean,
    -- Funeral homes only (B3): services, repatriation countries (ISO 3166-1 alpha-2), regions served.
    services               text[] NOT NULL DEFAULT '{}' CHECK (services <@ ARRAY['WASHING', 'TRANSPORT', 'REPATRIATION']),
    repatriation_countries text[] NOT NULL DEFAULT '{}'
        CHECK (array_to_string(repatriation_countries, ',') ~ '^([A-Z]{2}(,|$))*$'),
    service_regions        text[] NOT NULL DEFAULT '{}' CHECK (service_regions <@ ARRAY['BRUSSELS', 'WALLONIA', 'FLANDERS']),
    -- Consulates only (B4): the country represented.
    country                text CHECK (country ~ '^[A-Z]{2}$'),
    -- CONTENT only: localized texts of the file (note, jurisdiction, documents) and its sources (N10), as in the YAML.
    details                jsonb CHECK (jsonb_typeof(details) = 'object'),
    -- A CASE, not an AND: PostgreSQL does not promise to evaluate jsonb_typeof before jsonb_array_length.
    sources                jsonb CHECK (CASE WHEN sources IS NULL THEN true
                                             WHEN jsonb_typeof(sources) = 'array' THEN jsonb_array_length(sources) >= 1
                                             ELSE false END),
    verified_at            date NOT NULL,
    -- BACKOFFICE only: the admin account that verified the entry (E2). Foreign key added with account (M2-15).
    verified_by            uuid,
    withdrawn_at           timestamptz,
    created_at             timestamptz NOT NULL DEFAULT now(),
    updated_at             timestamptz NOT NULL DEFAULT now(),
    -- Target of the composite foreign keys that restrict a reference to a type (publisher, announcement.mosque_id).
    CONSTRAINT organization_id_type_unique UNIQUE (id, type),
    CONSTRAINT organization_managed_by_type CHECK ((type IN ('MOSQUE', 'FUNERAL_HOME')) = (managed_by = 'BACKOFFICE')),
    CONSTRAINT organization_content_fields CHECK (
        (managed_by = 'CONTENT') = (content_key IS NOT NULL)
        AND (managed_by = 'CONTENT') = (content_revision IS NOT NULL)
        AND (managed_by = 'CONTENT') = (sources IS NOT NULL)
        AND (managed_by = 'CONTENT' OR details IS NULL)
        AND (managed_by = 'BACKOFFICE' OR verified_by IS NULL)),
    CONSTRAINT organization_country_of_consulate CHECK ((type = 'CONSULATE') = (country IS NOT NULL)),
    CONSTRAINT organization_washing_room_of_mosque CHECK (washing_room IS NULL OR type = 'MOSQUE'),
    CONSTRAINT organization_funeral_home_fields CHECK (
        type = 'FUNERAL_HOME'
        OR (cardinality(services) = 0 AND cardinality(repatriation_countries) = 0 AND cardinality(service_regions) = 0)),
    CONSTRAINT organization_repatriation_service CHECK (cardinality(repatriation_countries) = 0 OR 'REPATRIATION' = ANY (services)),
    CONSTRAINT organization_commune_of_commune CHECK (type <> 'COMMUNE' OR commune_nis IS NOT NULL)
);

-- One active "commune" entry per commune: the target of the "call the commune" buttons (A5).
CREATE UNIQUE INDEX organization_one_active_commune ON organization (commune_nis) WHERE type = 'COMMUNE' AND withdrawn_at IS NULL;
-- Foreign keys only: no GiST index on location before a measure shows a need (a few hundred rows).
CREATE INDEX organization_commune_nis_idx ON organization (commune_nis);
