-- Fixture of infra/ci/check-fictitious-names.sh --self-test: the checker must report every line that holds the
-- unmarked test name, and no other line.
INSERT INTO announcement (id, deceased_display, commune)
VALUES (uuidv7(), 'Sans Marqueur', 'Molenbeek-Saint-Jean'),
       (uuidv7(), 'Fictif Correct', 'Anderlecht'),
       (uuidv7(), E'Sans Marqueur', 'Forest'),
       (uuidv7(), 'Sans Marqueur'::text, 'Evere'),
       (uuidv7(), 'Sans Marqueur' || ' Fictif', 'Uccle');

UPDATE announcement SET deceased_display = 'Sans Marqueur' WHERE id IS NOT NULL;
INSERT INTO "announcement" ("id", "commune", "deceased_display") VALUES (uuidv7(), 'Jette', 'Sans Marqueur');
