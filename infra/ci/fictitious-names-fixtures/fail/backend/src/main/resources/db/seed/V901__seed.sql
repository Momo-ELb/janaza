-- Fixture of infra/ci/check-fictitious-names.sh --self-test: the checker must report every line that holds the
-- unmarked test name, and no other line. A seed under backend/src/main is in the scope.
INSERT INTO announcement (id, deceased_display, commune)
VALUES (uuidv7(), 'Sans Marqueur', 'Molenbeek-Saint-Jean'),
       (uuidv7(), 'Fictif Correct', 'Anderlecht'),
       (uuidv7(), E'Sans Marqueur', 'Forest'),
       (uuidv7(), 'Sans Marqueur'::text, 'Evere'),
       (uuidv7(), 'Sans Marqueur' || ' Fictif', 'Uccle'),
       (uuidv7(), CASE WHEN random() < 0.5 THEN 'Sans Marqueur' ELSE NULL END, 'Jette');

UPDATE announcement SET deceased_display = 'Sans Marqueur' WHERE id IS NOT NULL;
UPDATE announcement SET "deceased_display" = 'Sans Marqueur';
INSERT INTO "announcement" ("id", "commune", "deceased_display") VALUES (uuidv7(), 'Jette', 'Sans Marqueur');

INSERT INTO announcement (id, deceased_display, commune)
SELECT uuidv7(), 'Sans Marqueur', 'Evere'
UNION ALL
SELECT uuidv7(), 'Fictif Union', 'Forest'
UNION ALL
SELECT uuidv7(), 'Sans Marqueur', 'Uccle';

INSERT INTO announcement (id, deceased_display, commune)
SELECT uuidv7(), CASE WHEN g % 2 = 0 THEN 'Sans Marqueur' ELSE 'Fictif Pair' END, 'Ixelles'
FROM generate_series(1, 4) AS g;

SELECT 'Sans Marqueur' AS deceased_display;

UPDATE announcement SET details = '{"deceasedDisplay": "Sans Marqueur"}'::jsonb;

DO $$
BEGIN
    UPDATE announcement SET deceased_display = 'Sans Marqueur' WHERE commune = 'Forest';
END
$$;
