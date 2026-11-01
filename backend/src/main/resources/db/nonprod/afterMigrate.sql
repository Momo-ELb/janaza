-- Outside production only (classpath:db/nonprod, added to the Flyway locations unless JANAZA_ENVIRONMENT=production):
-- a deceased name is NULL, "Fictif" or starts with "Fictif " (CLAUDE.md: fictitious data only; review point M2-16).
-- The reference control; infra/ci/check-fictitious-names.sh stays as a net on the repository. Runs after every migrate,
-- idempotent: the constraint is added once, and again if a later migration dropped it.
DO $$
BEGIN
    IF to_regclass('announcement') IS NOT NULL AND NOT EXISTS (
        SELECT FROM pg_constraint
        WHERE conrelid = 'announcement'::regclass AND conname = 'announcement_fictitious_name_nonprod'
    ) THEN
        ALTER TABLE announcement ADD CONSTRAINT announcement_fictitious_name_nonprod
            CHECK (deceased_display IS NULL OR deceased_display = 'Fictif' OR deceased_display LIKE 'Fictif %');
    END IF;
END
$$;
