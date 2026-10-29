-- Port of StageKamp V2__create_commune.sql (ADR 0001): same table, same 19 Brussels communes.
-- and resident prices all refer to them.
CREATE TABLE commune (
    nis_code text PRIMARY KEY CHECK (nis_code ~ '^[0-9]{5}$'),
    name_fr  text NOT NULL,
    name_nl  text,
    region   text NOT NULL CHECK (region IN ('BRUSSELS', 'WALLONIA', 'FLANDERS'))
);

COMMENT ON COLUMN commune.name_nl IS 'Dutch name; set for Brussels and Flemish communes.';

-- Source: Statbel, TU_COM_REFNIS (nomenclature in force on 2026-10-24).
-- Statbel lists Forest as "Forest (Bruxelles-Capitale)" / "Vorst (Brussel-Hoofdstad)".
INSERT INTO commune (nis_code, name_fr, name_nl, region) VALUES
    ('21001', 'Anderlecht', 'Anderlecht', 'BRUSSELS'),
    ('21002', 'Auderghem', 'Oudergem', 'BRUSSELS'),
    ('21003', 'Berchem-Sainte-Agathe', 'Sint-Agatha-Berchem', 'BRUSSELS'),
    ('21004', 'Bruxelles', 'Brussel', 'BRUSSELS'),
    ('21005', 'Etterbeek', 'Etterbeek', 'BRUSSELS'),
    ('21006', 'Evere', 'Evere', 'BRUSSELS'),
    ('21007', 'Forest', 'Vorst', 'BRUSSELS'),
    ('21008', 'Ganshoren', 'Ganshoren', 'BRUSSELS'),
    ('21009', 'Ixelles', 'Elsene', 'BRUSSELS'),
    ('21010', 'Jette', 'Jette', 'BRUSSELS'),
    ('21011', 'Koekelberg', 'Koekelberg', 'BRUSSELS'),
    ('21012', 'Molenbeek-Saint-Jean', 'Sint-Jans-Molenbeek', 'BRUSSELS'),
    ('21013', 'Saint-Gilles', 'Sint-Gillis', 'BRUSSELS'),
    ('21014', 'Saint-Josse-ten-Noode', 'Sint-Joost-ten-Node', 'BRUSSELS'),
    ('21015', 'Schaerbeek', 'Schaarbeek', 'BRUSSELS'),
    ('21016', 'Uccle', 'Ukkel', 'BRUSSELS'),
    ('21017', 'Watermael-Boitsfort', 'Watermaal-Bosvoorde', 'BRUSSELS'),
    ('21018', 'Woluwe-Saint-Lambert', 'Sint-Lambrechts-Woluwe', 'BRUSSELS'),
    ('21019', 'Woluwe-Saint-Pierre', 'Sint-Pieters-Woluwe', 'BRUSSELS');
