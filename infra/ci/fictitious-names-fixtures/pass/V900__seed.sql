-- Fixture of infra/ci/check-fictitious-names.sh --self-test: every deceased name below is acceptable.
COMMENT ON COLUMN announcement.deceased_display IS 'Shown with consent only (N5); purged 7 days after the prayer';
ALTER TABLE announcement ADD CONSTRAINT deceased_display_length CHECK (char_length(deceased_display) <= 120);

INSERT INTO announcement (id, deceased_display, deceased_gender, commune)
VALUES (uuidv7(), 'Fictif Seed Un', 'FEMALE', 'Molenbeek-Saint-Jean'),
       (uuidv7(), NULL, 'MALE', 'Anderlecht'),
       (uuidv7(), 'Fictif ' || 'Seed Deux', 'MALE', 'Forest'),
       (uuidv7(), 'un frère de la communauté'::text, 'MALE', 'Evere'),
       (uuidv7(), concat('Fictif ', 'Seed Trois'), 'FEMALE', 'Uccle');

INSERT INTO commune (id, name, region) VALUES (uuidv7(), 'Bruxelles', 'BXL');

UPDATE announcement SET deceased_display = NULL, purged_at = now() WHERE expires_at < now();
SELECT id FROM announcement WHERE deceased_display = 'Fictif Seed Un' AND commune = 'Forest';
