# M2-09 et M2-10 — Référentiels : communes, organisations, cimetières

- **Tâches** : M2-09 (communes et organisations, 1 DJ), M2-10 (cimetières, 0,5 DJ). Agent : `backend-dev`.
- **Exigences** : B1, B2, B3, B4, B5, E2, N7, N10, ADR 0003 et 0006 (amendements du 2026-10-29), ADR 0001 (reprise de StageKamp).
- **Dépend de** : rien. **Débloque** : M2-12 (import), M2-13 (lecture), M2-14 (signalements).
- **Contrat de contenu** : `content/schema/*.schema.json` (v1) et `content/schema/examples/`.

## 1. Périmètre

Trois migrations Flyway, sans endpoint ni entité JPA : les lectures de M2-13 passent par `JdbcClient`, comme la recherche de StageKamp. Les tables reçoivent :
- les mosquées et les pompes funèbres saisies plus tard dans le back-office (M2-27). D'ici là, seuls les tests en écrivent ;
- les communes, l'intercommunale et les consulats importés de `content/directory/` (M2-12) ;
- les cimetières importés de `content/directory/cemeteries/` (M2-12).

Conventions de l'ADR 0003, point 1 : tables au singulier, `uuidv7()`, énumérations en `text` avec `CHECK`, dates de règle en `date`, instants en `timestamptz`. Les colonnes `jsonb` gardent la forme du YAML validé (clés en snake_case : `always_open`, `time_zone`, `verified_at`) ; l'API les traduit en camelCase.

## 2. Numérotation des migrations du sprint 2

| Migration | Tâche | Contenu |
| --- | --- | --- |
| `V2__create_commune.sql` | M2-09 | Communes (copie de StageKamp) |
| `V3__create_organization.sql` | M2-09 | Organisations |
| `V4__create_cemetery.sql` | M2-10 | Cimetières |
| `V5__create_checklist_and_content_import.sql` | M2-12 | Checklists et journal d'import (spec M2-12) |
| `V6__create_report.sql` | M2-14 | Signalements (spec M2-14) |

M2-11 et M2-13 n'ont pas de migration. Les numéros sont réservés : si M2-14 est intégré avant M2-12, les bases locales qui ont déjà V6 refusent V5 (Flyway sans `outOfOrder`). Le lead intègre donc dans l'ordre V2 → V6, ou recrée les bases locales (`podman-compose down -v`).

## 3. `V2__create_commune.sql` (M2-09)

Copie octet pour octet de `StageKamp/backend/src/main/resources/db/migration/V2__create_commune.sql` : table `commune (nis_code, name_fr, name_nl, region)` et les 19 communes bruxelloises (Statbel, nomenclature du 2026-10-24). Seule la première ligne change :

```sql
-- Port of StageKamp V2__create_commune.sql (ADR 0001): same table, same 19 Brussels communes.
```

La région existe déjà (`region`, `CHECK` sur `BRUSSELS`, `WALLONIA`, `FLANDERS`). **Pas de centroïde ni de `boundary` ici** : la recherche par commune de M2-13 filtre sur `commune_nis`, et la zone « commune + rayon » des abonnements (ADR 0004) a besoin du contour officiel, pas d'un centroïde. Le contour arrive avec son premier usage, en M2-31, dans sa propre migration, avec la source, la licence et la date du jeu de données dans l'en-tête (amendement du 2026-10-29 de l'ADR 0003).

## 4. `V3__create_organization.sql` (M2-09)

```sql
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
```

Notes :
- `on_call` est écrit par le back-office (M2-27) et, pour les fiches de contenu, calculé par l'import : vrai si au moins un numéro a `always_open`.
- `confirmed_public` (YAML) ne sert qu'à la validation : il n'est pas stocké.
- Une organisation n'est jamais supprimée par l'import : un fichier retiré pose `withdrawn_at` (ADR 0006, point 6).

## 5. `V4__create_cemetery.sql` (M2-10)

```sql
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
```

Le type du gestionnaire (`COMMUNE` ou `INTERCOMMUNALE`) et l'existence des communes de `resident_communes` sont vérifiés par `validateContent` et l'import, pas par la base : ce ne sont pas des règles critiques au sens de l'ADR 0003.

## 6. Correspondance YAML → colonnes (pour M2-12)

| YAML (`content/directory/…`) | Table, colonnes |
| --- | --- |
| `authorities/<clé>.yaml` | `organization` : `type` (COMMUNE, INTERCOMMUNALE), `managed_by = CONTENT`, `content_key = <clé>`, `name.fr` → `name`, `name.nl` → `name_nl`, `region`, `commune` → `commune_nis`, `address`, `location` → `ST_MakePoint(lon, lat)::geography`, `contacts.phones` → `phones`, `contacts.email`, `contacts.website`, `on_call` calculé, `{note}` → `details`, `sources`, `verified_at` |
| `consulates/<clé>.yaml` | `organization` : `type = CONSULATE`, `country`, et `{note, jurisdiction, documents}` → `details` ; le reste comme ci-dessus |
| `cemeteries/<clé>.yaml` | `cemetery` : `key = <clé>`, `manager` → `manager_key`, `conditions.residents.rule` → `residents`, `.communes` → `resident_communes`, `conditions.concession.rule` → `concession`, `.bodies` → `concession_bodies`, `.durations_years` → `concession_years`, `conditions.shroud`, `conditions.orientation`, `places.count/sources/verified_at` → `places_*`, `note`, le reste comme ci-dessus |

## 7. Données personnelles et rétention

- Aucune de ces tables ne contient le nom d'une personne : des noms d'organisations et de lieux, des contacts professionnels (N7). Elles n'ont donc ni `expires_at` ni `purged_at` : c'est l'exception de l'ADR 0003, point 7, pour les contacts professionnels des fiches, corrigés ou retirés sur demande et revérifiés tous les 90 jours (E2).
- `verified_by` est un identifiant de compte admin, jamais renvoyé par l'API publique.
- La personne de référence d'un publisher (N7) va dans `publisher` (M2-15), jamais dans `organization`.

## 8. Tests (tester vérifie)

Tests d'intégration Testcontainers sur `postgis/postgis:18-3.6`, dans `backend/src/test/kotlin/be/mazipro/janaza/reference/` ; noms de test avec les identifiants d'exigences. Les noms d'organisations de test commencent par `Fictif `.

1. **Communes (M2-09)** : les 19 lignes ont les codes, noms et région de StageKamp ; le fichier V2 de Janaza ne diffère de celui de StageKamp que par sa première ligne (test qui compare au fichier attendu embarqué dans les ressources de test, ou revue du diff).
2. **Organisation, chaque contrainte refuse sa ligne** (une ligne valide de chaque type est d'abord acceptée) :
   - `MOSQUE` en `CONTENT`, `CONSULATE` en `BACKOFFICE` (`organization_managed_by_type`) ;
   - `CONTENT` sans `content_key`, sans `content_revision` ou sans `sources` ; `BACKOFFICE` avec `content_key`, avec `details` ; `CONTENT` avec `verified_by` ;
   - `sources` vide (`[]`) ou qui n'est pas un tableau ;
   - `CONSULATE` sans `country`, `MOSQUE` avec `country` ;
   - `washing_room` sur une pompe funèbre ; `services` sur une mosquée ; `repatriation_countries` sans le service `REPATRIATION` ;
   - langue `FR` (majuscules) ou `french` ; pays `ma` ; site `http://…` ; email sans `@` ;
   - `COMMUNE` sans `commune_nis` ; deux fiches `COMMUNE` actives pour la même commune (la deuxième est acceptée si la première a `withdrawn_at`) ;
   - `location` nulle ; `name` blanc.
3. **Organisation** : la contrainte `UNIQUE (id, type)` existe (`pg_constraint`), cible des clés composites de M2-15 et M2-16.
4. **Cimetière, chaque contrainte refuse sa ligne** : `EXISTING` sans `location` (un `PLANNED` sans adresse ni position est accepté) ; `places_available` sans source ou sans date ; `RESIDENTS_ONLY` sans commune ; `manager_key` inconnu ; `commune_nis` inconnu ; `concession_bodies = 0` ; `concession_years = {0}` ; valeur d'énumération inconnue (`shroud = 'YES'`).
5. **Aucune violation ne recopie de valeur dans les journaux** : rien à tester ici (pas de nom), le mécanisme général arrive en M2-14 (point 6 de sa spec).

Pas de changement d'`OpenApiDocumentTests` ni de l'e2e : M2-09 et M2-10 n'ajoutent aucun endpoint.

## 9. Hors périmètre

- Les endpoints de lecture (M2-13), l'import (M2-12), les signalements (M2-14).
- Le contour des communes (`boundary`) et la zone « commune + rayon » : M2-31.
- La clé étrangère de `verified_by` vers `account` : M2-15.
- Les horaires de prière du jour publiés par une mosquée (B2) : pas en V1 tant que le portail ne les saisit pas (décision « pas d'horaires calculés », section 14 du plan).
- Les index GiST : à ajouter seulement si une mesure le justifie (règle « mesurer avant d'indexer » de StageKamp).
