-- Review fixes of sprint 2 (amendments of 2026-10-29 of ADR 0003, ADR 0006 and the M2-12 and M2-14 specs).

-- 1. A NAME_WITHOUT_CONSENT report never carries a comment (ADR 0003, amendment of 2026-10-29; M2-14 amendment, point 1):
-- the family says that a name is published without consent, and the comment could only repeat that name.
ALTER TABLE report
    ADD CONSTRAINT report_name_without_consent_no_comment CHECK (type <> 'NAME_WITHOUT_CONSENT' OR comment IS NULL);

-- 2. Array columns: no NULL element, no empty element, one dimension, and each element anchored on its own pattern.
-- The checks of V3 and V4 tested the elements joined with commas: array_to_string() skips NULL elements, an empty
-- element or one holding a comma passed, and "0 < ALL (...)" is NULL, hence accepted, with a NULL element. The lists
-- of the directory then failed on such a row ({30,NULL} in concession_years gave a 500).
-- True when [elements] has one dimension (or none: empty), no NULL element, and every element matches [pattern].
-- A CASE, not an AND: array_position() raises an error on a multidimensional array, and PostgreSQL does not promise
-- the order in which it evaluates the operands of an AND. An SQL-standard body: parsed at creation, with its
-- dependencies recorded, and immutable, as a CHECK requires.
CREATE FUNCTION text_array_matches(elements text[], pattern text) RETURNS boolean
    LANGUAGE sql IMMUTABLE PARALLEL SAFE
RETURN CASE
    WHEN coalesce(array_ndims(elements), 1) <> 1 THEN false
    WHEN array_position(elements, NULL) IS NOT NULL THEN false
    ELSE NOT EXISTS (SELECT FROM unnest(elements) AS element WHERE element !~ pattern)
END;

ALTER TABLE organization
    DROP CONSTRAINT organization_languages_check,
    ADD CONSTRAINT organization_languages_check CHECK (text_array_matches(languages, '^[a-z]{2,3}$')),
    DROP CONSTRAINT organization_repatriation_countries_check,
    ADD CONSTRAINT organization_repatriation_countries_check CHECK (text_array_matches(repatriation_countries, '^[A-Z]{2}$')),
    -- "<@" already refuses a NULL or unknown element, but not a second dimension.
    ADD CONSTRAINT organization_arrays_one_dimension CHECK (
        coalesce(array_ndims(services), 1) = 1 AND coalesce(array_ndims(service_regions), 1) = 1);

ALTER TABLE cemetery
    DROP CONSTRAINT cemetery_resident_communes_check,
    ADD CONSTRAINT cemetery_resident_communes_check CHECK (text_array_matches(resident_communes, '^[0-9]{5}$')),
    DROP CONSTRAINT cemetery_concession_years_check,
    ADD CONSTRAINT cemetery_concession_years_check CHECK (CASE
        WHEN coalesce(array_ndims(concession_years), 1) <> 1 THEN false
        WHEN array_position(concession_years, NULL) IS NOT NULL THEN false
        ELSE 0 < ALL (concession_years) AND 100 > ALL (concession_years) END);

-- 3. Import format (ADR 0006 and M2-12 spec, amendments of 2026-10-29): each IMPORTED line records the version of the
-- mapping from files to rows and the fingerprint of the schemas it was imported with. When either differs from the
-- running backend's, every file is imported again, so that a change of mapping reaches the rows already imported.
-- The lines imported before V7 have neither: they are imported again once.
ALTER TABLE content_import
    ADD COLUMN format_version integer CHECK (format_version >= 1),
    ADD COLUMN schemas_sha256 text CHECK (schemas_sha256 ~ '^[0-9a-f]{64}$'),
    ADD CONSTRAINT content_import_format_of_imported CHECK (
        num_nulls(format_version, schemas_sha256) = 2
        OR (result = 'IMPORTED' AND num_nulls(format_version, schemas_sha256) = 0));
