-- Communes outside the Brussels-Capital Region where a Brussels commune manages a cemetery (review point of sprint 3):
-- Forest's cemetery lies in Alsemberg (Beersel), Etterbeek's in Wezembeek-Oppem. A cemetery's commune is the commune of
-- the place (content/schema/cemetery.schema.json, "commune"), its manager may be another commune (manager_key), and
-- its region is the region of the place (ADR 0003, amendment of 2026-10-29). These rows serve the directory only: no
-- zone subscription in V1 (M2-31), so they need no boundary.
-- Source: Statbel, REFNIS nomenclature in force since 2025-01-01 (565 communes), file REFNIS_2025.csv,
-- https://statbel.fgov.be/sites/default/files/Over_Statbel_FR/Nomenclaturen/REFNIS_2025.csv, checked on 2026-10-31:
-- 23003 Beersel and 23103 Wezembeek-Oppem, Dutch-language communes (the same name in both columns) of the arrondissement
-- of Halle-Vilvoorde (23000), province of Flemish Brabant (20001), Flemish Region (02000).
INSERT INTO commune (nis_code, name_fr, name_nl, region) VALUES
    ('23003', 'Beersel', 'Beersel', 'FLANDERS'),
    ('23103', 'Wezembeek-Oppem', 'Wezembeek-Oppem', 'FLANDERS');
