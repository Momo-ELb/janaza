# M2-16 et M2-17 — Table `announcement`, garde des noms fictifs hors production, publication et mode essai

- **Tâches** : M2-16 (0,5 DJ, migration et garde hors production) et M2-17 (1 DJ, publication et mode essai). Agents : `backend-dev`, `tester` (e2e), `devops` (variables d'environnement). **Passage `privacy-officer` obligatoire** : nom du défunt et consentement.
- **Exigences** : C1, C2, C5, E1, E3, N5, N10, N16, ADR 0003 (points 1, 2 « announcement », 4, 5 et 6), ADR 0004 (point 1 : rien n'est diffusé), ADR 0005 (point 2 : identifiant court).
- **Dépend de** : M2-15 (`publisher`, `audit_log`, rôles, refus par défaut).
- **Reprise de StageKamp** : rien pour l'annonce elle-même (propre à Janaza). Lecture stricte des corps, erreurs groupées et `toString()` masqué, comme `ReportRequest` (M2-14).
- **Point de revue repris** (revue `tech-lead` du sprint 1, M2-16) : contrainte hors production par un callback Flyway `afterMigrate`, contrôle de référence des noms fictifs ; la garde statique de CI reste un filet.
- **Revue privacy du 2026-10-31** (`docs/legal/sprint-3-specs-annonces.md`) appliquée :
  - P4 : environnement lié à un projet Firebase exact et à l'adresse publique ;
  - P7 : preuve du consentement immuable après la publication ;
  - P8 : les actions d'audit des annonces sont déjà dans la liste fermée de V9 (M2-15) ;
  - P2 : `withdrawalUrl` masqué ;
  - P14 : sonde de locale sans nom réaliste.

## 1. Périmètre

- Migration `V10__create_announcement.sql` : la table, ses contraintes, son déclencheur, ses colonnes générées, et la clé étrangère de `report.announcement_id` (S10).
- Callback `db/nonprod/afterMigrate.sql` et variable `JANAZA_ENVIRONMENT`.
- `POST /api/v1/publisher/announcements` : publication, anonyme par défaut, réservée aux publishers confirmés (`trusted_at`).
- `POST /api/v1/publisher/announcements/test` : mode essai, qui n'écrit aucune annonce et pose seulement `publisher.test_announcement_at` (E1).
- Le service unique des transitions et le composant unique des réponses (créés ici, complétés en M2-18 à M2-21).
- Événements de domaine publiés à la publication : la couture où M2-32 branchera la diffusion. **Rien n'est diffusé** dans ce sprint (ADR 0004, point 1).

## 2. Migration `V10__create_announcement.sql`

Elle implémente l'ADR 0003 tel quel. Ajouts, tous dans l'esprit du point 1 (« les règles critiques sont garanties par la base ») :
- un garde de locale en tête ;
- dans le déclencheur : colonnes immuables, statuts terminaux, pas de « dé-purge », report seulement vers plus tard ;
- dans le déclencheur, après la publication : la preuve du consentement (`consent_text_version`, `published_at`) est immuable, et `publisher_id` ne peut que passer à `NULL` (P7) ;
- la contrainte `announcement_purged_when_ended` : une annonce retirée ou expirée est toujours purgée.

```sql
-- The name format relies on the database's character classes (LC_CTYPE en_US.utf8 in postgis/postgis:18-3.6): refuse
-- to migrate a database whose locale would not see Arabic or Turkish letters as letters. The probe is "Fictif" and
-- isolated letters (alif, ba, ta; İ, Ö, Ç), not a name.
DO $$
BEGIN
    IF NOT (U&'Fictif \0627\0628\062A \0130\00D6\00C7' ~ '^[[:alpha:] ]+$') THEN
        RAISE EXCEPTION 'the database locale must classify non-ASCII letters as [[:alpha:]] (UTF-8 LC_CTYPE)';
    END IF;
END
$$;

-- Janaza announcements (C1-C6, E1, E3, N5; ADR 0003, points 2 and 4 to 6). The rules that protect a name are enforced
-- here, whatever code writes: anonymous by default, a name only with consent and only at publication, its format,
-- the prayer date bound, the deadlines (generated, never written), and nothing identifying left in a purged row.
-- No other free text than the consented name (ADR 0003, point 2).
CREATE TABLE announcement (
    id                    uuid PRIMARY KEY DEFAULT uuidv7(),
    -- 10 base62 characters from a cryptographic generator, unrelated to the id (ADR 0005, point 2).
    short_id              text NOT NULL UNIQUE CHECK (short_id ~ '^[0-9A-Za-z]{10}$'),
    -- The publishing organization, a mosque or a funeral home, and the publisher (NULL if that row disappears).
    organization_id       uuid NOT NULL,
    organization_type     text NOT NULL CHECK (organization_type IN ('MOSQUE', 'FUNERAL_HOME')),
    publisher_id          uuid REFERENCES publisher (id) ON DELETE SET NULL,
    -- The place of the prayer: a mosque.
    mosque_id             uuid NOT NULL,
    mosque_type           text NOT NULL DEFAULT 'MOSQUE' CHECK (mosque_type = 'MOSQUE'),
    -- Written by the API with the injected clock; immutable (trigger below), since the prayer date bound depends on it.
    created_at            timestamptz NOT NULL,
    -- Local date in Brussels. No prayer time is computed (N12): the prayer and an optional estimate.
    prayer_date           date NOT NULL,
    prayer                text NOT NULL CHECK (prayer IN ('FAJR', 'DHUHR', 'JUMUA', 'ASR', 'MAGHRIB', 'ISHA')),
    estimated_time        time CHECK (extract(second FROM estimated_time) = 0),
    burial_kind           text NOT NULL CHECK (burial_kind IN ('UNKNOWN', 'CEMETERY', 'REPATRIATION')),
    burial_cemetery_key   text REFERENCES cemetery (key),
    repatriation_country  text CHECK (repatriation_country ~ '^[A-Z]{2}$'),
    -- ISO 639 code in lower case, as organization.languages.
    ceremony_language     text CHECK (ceremony_language ~ '^[a-z]{2,3}$'),
    gender                text CHECK (gender IN ('MALE', 'FEMALE')),
    -- Anonymous by default (ADR 0003, point 4): deceased_display holds the consented name only; NULL means anonymous,
    -- and each client shows the formula in the reader's language from gender.
    consent_name          boolean NOT NULL DEFAULT false,
    -- Version of the consent box text the publisher saw (R18); the author and the time are in audit_log.
    consent_text_version  text CHECK (consent_text_version ~ '^[0-9]{4}-[0-9]{2}-[0-9]{2}$'),
    deceased_display      text,
    status                text NOT NULL CHECK (status IN ('DRAFT', 'PUBLISHED', 'WITHDRAWN', 'EXPIRED')),
    published_at          timestamptz,
    corrected_at          timestamptz,
    -- Written by the broadcast (M2-32): the first correction pushed.
    update_pushed_at      timestamptz,
    -- A posteriori review by the team (E1).
    reviewed_at           timestamptz,
    withdrawn_at          timestamptz,
    withdrawn_by          text CHECK (withdrawn_by IN ('PUBLISHER', 'TEAM', 'RELATIVE')),
    -- SHA-256 (hex) of the token of the family's withdrawal link (C6, R7); the token is never stored nor logged.
    withdrawal_token_hash text UNIQUE CHECK (withdrawal_token_hash ~ '^[0-9a-f]{64}$'),
    -- End of the name: midnight in Brussels at the end of the day after the prayer (ADR 0003, point 6).
    name_expires_at       timestamptz GENERATED ALWAYS AS (((prayer_date + 2)::timestamp AT TIME ZONE 'Europe/Brussels')) STORED,
    -- End of the announcement: midnight in Brussels at the start of the 7th day after the prayer (C5).
    expires_at            timestamptz GENERATED ALWAYS AS (((prayer_date + 7)::timestamp AT TIME ZONE 'Europe/Brussels')) STORED,
    purged_at             timestamptz,
    CONSTRAINT announcement_organization_fkey FOREIGN KEY (organization_id, organization_type) REFERENCES organization (id, type),
    CONSTRAINT announcement_mosque_fkey FOREIGN KEY (mosque_id, mosque_type) REFERENCES organization (id, type),
    -- No name without the consent box (C2): verified 2026-10-28 (ADR 0003, point 4).
    CONSTRAINT announcement_name_needs_consent CHECK (deceased_display IS NULL OR consent_name),
    CONSTRAINT announcement_consent_has_version CHECK (NOT consent_name OR consent_text_version IS NOT NULL),
    -- 2 to 80 characters: letters of any script, spaces, apostrophes, hyphens and periods; a letter first; no digit,
    -- hence no date of birth; no leading or trailing space.
    CONSTRAINT announcement_name_format CHECK (deceased_display IS NULL OR (
        char_length(deceased_display) BETWEEN 2 AND 80
        AND deceased_display ~ '^[[:alpha:]][[:alpha:] ''’.-]*$'
        -- glibc's [[:alpha:]] also matches the digits of other scripts (verified on the image): refuse them explicitly
        -- (ASCII, Arabic-Indic, extended Arabic-Indic, Devanagari, Bengali, full width). The API refuses any \p{N}.
        AND deceased_display !~ '[0-9٠-٩۰-۹०-९০-৯０-９]'
        AND deceased_display = btrim(deceased_display))),
    -- Within the 10 days that follow the creation, in Brussels (ADR 0003, point 5): no constraint depends on now().
    CONSTRAINT announcement_prayer_date_bound CHECK (
        prayer_date BETWEEN (created_at AT TIME ZONE 'Europe/Brussels')::date
                        AND (created_at AT TIME ZONE 'Europe/Brussels')::date + 10),
    CONSTRAINT announcement_jumua_on_friday CHECK (prayer <> 'JUMUA' OR extract(isodow FROM prayer_date) = 5),
    -- The burial details that go with the kind; a purged row has lost them.
    CONSTRAINT announcement_burial_details CHECK (CASE burial_kind
        WHEN 'CEMETERY' THEN repatriation_country IS NULL AND (burial_cemetery_key IS NOT NULL OR purged_at IS NOT NULL)
        WHEN 'REPATRIATION' THEN burial_cemetery_key IS NULL AND (repatriation_country IS NOT NULL OR purged_at IS NOT NULL)
        ELSE num_nulls(burial_cemetery_key, repatriation_country) = 2 END),
    -- Status and timestamps (ADR 0003, point 5). A withdrawn or expired row is always purged, in the same transaction.
    CONSTRAINT announcement_status_timestamps CHECK (CASE status
        WHEN 'DRAFT' THEN published_at IS NULL AND withdrawn_at IS NULL
        WHEN 'PUBLISHED' THEN published_at IS NOT NULL AND withdrawn_at IS NULL
        WHEN 'WITHDRAWN' THEN published_at IS NOT NULL AND withdrawn_at IS NOT NULL
        ELSE withdrawn_at IS NULL END),
    CONSTRAINT announcement_withdrawn_by CHECK ((withdrawn_at IS NULL) = (withdrawn_by IS NULL)),
    CONSTRAINT announcement_published_fields CHECK (
        published_at IS NOT NULL OR num_nulls(corrected_at, update_pushed_at, reviewed_at) = 3),
    CONSTRAINT announcement_purged_when_ended CHECK ((status IN ('WITHDRAWN', 'EXPIRED')) = (purged_at IS NOT NULL)),
    CONSTRAINT announcement_live_fields CHECK (
        purged_at IS NOT NULL OR (gender IS NOT NULL AND (status <> 'PUBLISHED' OR withdrawal_token_hash IS NOT NULL))),
    -- Nothing identifying in a purged row (ADR 0003, points 6 and 7; R21).
    CONSTRAINT announcement_purged_row CHECK (purged_at IS NULL OR num_nulls(
        deceased_display, gender, withdrawal_token_hash, burial_cemetery_key, repatriation_country, ceremony_language,
        estimated_time) = 7)
);

-- Foreign keys, the public feed (status, prayer date) and the hourly job (deadlines of the rows not purged).
CREATE INDEX announcement_organization_id_idx ON announcement (organization_id, prayer_date);
CREATE INDEX announcement_mosque_id_idx ON announcement (mosque_id, prayer_date);
CREATE INDEX announcement_publisher_id_idx ON announcement (publisher_id);
CREATE INDEX announcement_burial_cemetery_key_idx ON announcement (burial_cemetery_key);
CREATE INDEX announcement_live_idx ON announcement (expires_at) WHERE purged_at IS NULL;
CREATE INDEX announcement_named_idx ON announcement (name_expires_at) WHERE deceased_display IS NOT NULL;

-- Rules that a CHECK cannot express, since they compare the row before and after (ADR 0003, points 4 and 5). The
-- messages carry no value (ADR 0003, point 1).
CREATE FUNCTION announcement_update_rules() RETURNS trigger
    LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.id <> OLD.id OR NEW.short_id <> OLD.short_id OR NEW.created_at <> OLD.created_at
        OR NEW.organization_id <> OLD.organization_id THEN
        RAISE EXCEPTION 'immutable announcement column' USING ERRCODE = 'restrict_violation';
    END IF;
    IF OLD.status IN ('WITHDRAWN', 'EXPIRED') AND NEW.status <> OLD.status THEN
        RAISE EXCEPTION 'announcement status is final' USING ERRCODE = 'restrict_violation';
    END IF;
    IF OLD.purged_at IS NOT NULL AND NEW.purged_at IS DISTINCT FROM OLD.purged_at THEN
        RAISE EXCEPTION 'purged announcement' USING ERRCODE = 'restrict_violation';
    END IF;
    -- A prayer can only be postponed (ADR 0003, point 5).
    IF NEW.prayer_date < OLD.prayer_date THEN
        RAISE EXCEPTION 'prayer date can only move later' USING ERRCODE = 'restrict_violation';
    END IF;
    IF OLD.status <> 'DRAFT' THEN
        -- The proof of consent (R18): which text, when, by whom. The publisher may only become NULL, when its pseudonymous
        -- row is deleted 12 months after its purge (M2-20).
        IF NEW.consent_text_version IS DISTINCT FROM OLD.consent_text_version
            OR NEW.published_at IS DISTINCT FROM OLD.published_at THEN
            RAISE EXCEPTION 'consent proof is immutable after publication' USING ERRCODE = 'restrict_violation';
        END IF;
        IF NEW.publisher_id IS DISTINCT FROM OLD.publisher_id AND NEW.publisher_id IS NOT NULL THEN
            RAISE EXCEPTION 'publisher can only be cleared after publication' USING ERRCODE = 'restrict_violation';
        END IF;
        -- A name is added only before publication (R18): never on a published row that had none, or no longer has one.
        IF NEW.deceased_display IS NOT NULL AND OLD.deceased_display IS NULL THEN
            RAISE EXCEPTION 'name cannot be added after publication' USING ERRCODE = 'restrict_violation';
        END IF;
        IF NEW.consent_name AND NOT OLD.consent_name THEN
            RAISE EXCEPTION 'consent cannot be given after publication' USING ERRCODE = 'restrict_violation';
        END IF;
    END IF;
    RETURN NEW;
END
$$;

CREATE TRIGGER announcement_update_rules BEFORE UPDATE ON announcement
    FOR EACH ROW EXECUTE FUNCTION announcement_update_rules();

-- Reports on an announcement (M2-14, S10 of docs/legal/m2-14-signalements.md): the foreign key announced by V6,
-- validated. An orphan row, possible only through manual SQL, makes this migration fail, as intended.
ALTER TABLE report
    ADD CONSTRAINT report_announcement_id_fkey FOREIGN KEY (announcement_id) REFERENCES announcement (id) ON DELETE CASCADE;
```

Les actions d'audit des annonces, de la modération et du job sont déjà dans la liste fermée de V9 (M2-15, P8) : V10 n'y touche pas. `AuditField` reçoit en même temps les listes des cibles `ANNOUNCEMENT` (colonnes d'`announcement`) et `REPORT` (`status`, `reviewed_at`, `comment`, `purged_at`), vérifiées contre `information_schema.columns` (M2-15, section 7).

### 2.1 Vérification sur l'image (2026-10-31)

Vérifié avec Podman sur `docker.io/postgis/postgis:18-3.6` (PostgreSQL 18.6, `datctype` `en_US.utf8`, fournisseur `libc`), après V1 à V9 et le callback de la section 3. Tous les noms sont fictifs.

**Acceptés** :
- anonyme ;
- « Fictif Exemple » avec consentement et version ;
- « Fictif محمد بن عبد الله », et la même écriture avec harakat (« Fictif مُحَمَّد ») ;
- « Fictif İbrahim Öztürk-Çağlar », « Fictif M. O'Neil d’Ath » ;
- un nom de 80 caractères ;
- un brouillon qui reçoit un nom en passant à `PUBLISHED`.

**Refusés, avec la contrainte attendue** :

| Cas | Contrainte |
| --- | --- |
| nom sans consentement | `announcement_name_needs_consent` |
| consentement sans version | `announcement_consent_has_version` |
| « Fictif Exemple 1950 », « Fictif ١٩٥٠ » (chiffres arabes-indiens) | `announcement_name_format` |
| 81 caractères, espace final, virgule (« …, cancer »), émoji | `announcement_name_format` |
| « é » décomposé (lettre + accent combinant U+0301) | `announcement_name_format` : l'API normalise en NFC avant d'écrire (section 5.3) |
| date de prière la veille de la création, ou à création + 11 jours | `announcement_prayer_date_bound` |
| création à 23 h 30 UTC le 30/11 (le 1/12 à Bruxelles), prière le 30/11 | `announcement_prayer_date_bound` (le jour compte à Bruxelles, pas en UTC) |
| `JUMUA` un jeudi | `announcement_jumua_on_friday` |
| heure estimée avec secondes | `announcement_estimated_time_check` |
| `CEMETERY` sans clé ; `REPATRIATION` avec un cimetière ; `UNKNOWN` avec un pays | `announcement_burial_details` |
| cimetière inconnu | `announcement_burial_cemetery_key_fkey` |
| `mosque_id` d'une pompe funèbre | `announcement_mosque_fkey` |
| publiée par une commune | `announcement_organization_type_check` |
| `PUBLISHED` sans `published_at` | `announcement_status_timestamps` |
| `PUBLISHED` sans jeton, ou sans genre | `announcement_live_fields` |
| brouillon relu | `announcement_published_fields` |
| retirée non purgée, ou publiée avec `purged_at` | `announcement_purged_when_ended` |
| retirée sans `withdrawn_by` | `announcement_withdrawn_by` |
| ligne purgée qui garde le genre ou le nom | `announcement_purged_row` |
| écriture de `expires_at` | refusée par PostgreSQL (« cannot insert a non-DEFAULT value ») |
| signalement sur une annonce inconnue | `report_announcement_id_fkey` |

**Déclencheur** :
- refusés :
  - ajouter un nom après la publication, ou le remettre après l'anonymisation (« name cannot be added after publication ») ;
  - `consent_name` de faux à vrai (« consent cannot be given after publication ») ;
  - avancer la date (« prayer date can only move later ») ;
  - changer `created_at` ou `short_id` (« immutable announcement column ») ;
  - repasser une annonce retirée à `PUBLISHED` (« announcement status is final ») ;
- acceptés :
  - corriger l'orthographe d'un nom consenti ;
  - anonymiser (nom à `NULL`, consentement à faux) ;
  - reporter de 2 jours (au-delà de création + 10 : refusé par la contrainte) ;
  - retirer et purger en une seule requête, ou expirer et purger en une seule requête.

**Colonnes générées et changements d'heure** (valeurs identiques quel que soit le fuseau de la session) :

| `prayer_date` | `name_expires_at` (Bruxelles) | `expires_at` (Bruxelles) |
| --- | --- | --- |
| 2026-12-01 | 2026-12-03 00:00 +01 | 2026-12-08 00:00 +01 |
| 2027-03-26 | 2027-03-28 00:00 +01 (nuit du passage à l'heure d'été) | 2027-04-02 00:00 +02 |
| 2027-03-27 | 2027-03-29 00:00 +02 | 2027-04-03 00:00 +02 |
| 2027-10-24 | 2027-10-26 00:00 +02 | 2027-10-31 00:00 +02 (nuit du retour à l'heure d'hiver) |
| 2027-10-29 | 2027-10-31 00:00 +02 | 2027-11-05 00:00 +01 |
| 2027-10-30 | 2027-11-01 00:00 +01 | 2027-11-06 00:00 +01 |

**Second passage, après la revue privacy (2026-10-31, même image)** :
- le déclencheur refuse de changer `consent_text_version` ou `published_at` après la publication (« consent proof is immutable after publication »), et de remplacer `publisher_id` par un autre publisher (« publisher can only be cleared after publication ») ;
- il accepte `publisher_id` à `NULL`, et l'anonymisation, qui garde `consent_text_version` ;
- la suppression d'un publisher purgé depuis plus de 12 mois met à `NULL` le `publisher_id` d'une annonce vivante et d'une annonce retirée et purgée, sans erreur : l'action `ON DELETE SET NULL` passe par le déclencheur ;
- la sonde de locale passe dans la base `en_US.utf8`. Dans une base créée avec `LC_CTYPE 'C'`, la migration s'arrête : « the database locale must classify non-ASCII letters as [[:alpha:]] (UTF-8 LC_CTYPE) » ;
- avec la V9 de backend-dev (liste fermée des 21 actions du sprint), `PUBLISHER_DELETED` et `ANNOUNCEMENT_PUBLISHED` sont acceptés, `FICTIF_EXEMPLE` refusé.

**Constat** : la classe `[[:alpha:]]` de glibc compte aussi comme lettres les chiffres d'autres écritures (arabes-indiens, devanagari, pleine chasse), et les chiffres romains. D'où le refus explicite des chiffres dans la contrainte et le garde de locale en tête de migration. L'API, elle, refuse tout `\p{N}` (section 5.3).

**Remarque pour les tests** : hors production, la contrainte de la section 3 s'évalue aussi. Un nom qui ne commence pas par `Fictif` est refusé par `announcement_fictitious_name_nonprod` avant `announcement_name_format`. Les tests du format utilisent donc des noms qui commencent par « Fictif » (« Fictif Exemple 1950 », « Fictif Exemple, cancer »).

## 3. Garde des noms fictifs hors production

### 3.1 `JANAZA_ENVIRONMENT`

- Nouvelle propriété `janaza.environment` (`JANAZA_ENVIRONMENT`), **obligatoire, sans valeur par défaut** : `local`, `test`, `e2e`, `staging` ou `production`. Le backend ne démarre pas sans elle : un oubli se voit au déploiement, pas à la première annonce nominative.
- **Cohérence avec le projet Firebase, vérifiée au démarrage** (P4) :
  - `production` exige exactement `FirebaseProperties.PRODUCTION_PROJECT_ID` ;
  - `staging` exige exactement `FirebaseProperties.STAGING_PROJECT_ID` ;
  - `local`, `test` et `e2e` exigent un projet de `TEST_PROJECT_IDS` ;
  - le projet de production est refusé dans tout autre environnement que `production`.

  Les deux constantes valent `janaza-prod` et `janaza-staging` à titre provisoire. M2-37 les fixe à la création des projets Firebase, et un test vérifie qu'elles sont distinctes et hors de `TEST_PROJECT_IDS`.
- **Cohérence avec `JANAZA_PUBLIC_BASE_URL`, vérifiée au démarrage** (P4) :
  - `local`, `test` et `e2e` exigent l'hôte `localhost` ou `127.0.0.1` ;
  - `staging` et `production` exigent `https` et un autre hôte.

  Une instance déployée, qui sert une adresse publique, ne peut donc jamais être `e2e` (horloge pilotée, spec M2-20, section 8) ni `local`.
- Valeurs posées :
  - `.env.example` : `local` (`bootstrap.sh` complète déjà un ancien `infra/.env` avec les clés manquantes) ;
  - `infra/compose.e2e.yaml` : `e2e` ;
  - tests du backend : `test` (propriété système dans `build.gradle.kts`, à côté de `JANAZA_ENV_FILE`) ;
  - staging et production : M2-37.

### 3.2 Callback `classpath:db/nonprod/afterMigrate.sql`

```sql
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
```

- Un `FlywayConfigurationCustomizer` ajoute `classpath:db/nonprod` aux emplacements, sauf en `production`. Le fichier est dans `src/main/resources/db/nonprod/` : il est dans l'image. C'est l'environnement qui décide s'il s'applique.
- Vérifié le 2026-10-31 sur l'image : appliqué deux fois de suite sans erreur. Refuse « Exemple Fictif » et « Fictifx Exemple », accepte « Fictif » et « Fictif Exemple ».
- Une migration future qui touche `deceased_display` doit tenir compte de cette contrainte, présente hors production seulement.
- **Étiquetage erroné** : avec la section 3.1, une production ne peut plus démarrer étiquetée `staging` (projet exact), ni un staging étiqueté `production`. Restent deux filets :
  - `ApiExceptionHandler` traduit la violation de `announcement_fictitious_name_nonprod` en 400 sur `deceasedName` (« outside production, a name must start with "Fictif" »), et journalise en `ERROR` « non-production name guard refused a name: check JANAZA_ENVIRONMENT », sans valeur ;
  - **M2-37 vérifie au déploiement, dans les deux sens** (P4) : `SELECT count(*) FROM pg_constraint WHERE conname = 'announcement_fictitious_name_nonprod'` vaut 0 en production, et 1 en staging.
- **M2-37, procédure d'exploitation** : comment retirer la contrainte d'une base de production qui l'aurait reçue par erreur, une fois l'étiquette corrigée. Le callback ne fait qu'ajouter la contrainte : il ne la retire jamais. Commande : `ALTER TABLE announcement DROP CONSTRAINT announcement_fictitious_name_nonprod;`, lancée sans historique (`PSQL_HISTORY=/dev/null`) et inscrite au journal d'exploitation.

## 4. Organisation du code

- `announcement/rules/` (fonctions pures, **couverture Kover 100 %**, variante `rules` de M2-12) :
  - validation des champs ;
  - normalisation du nom ;
  - calcul des échéances pour l'aperçu (section 6), avec un test de parité contre les colonnes générées ;
  - règles de transition ;
  - `AnnouncementViews` (section 7).
- `announcement/lifecycle/` (**couverture 100 %**) : `AnnouncementTransitions`, **seul service qui écrit dans `announcement`** (ADR 0003, point 5 : « Les transitions passent par un seul service »), avec son dépôt. Publication ici ; corrections, anonymisation et retraits en M2-18 et M2-19 ; expiration et purge appelées par le job de M2-20.
- `announcement/` : contrôleurs et corps de requête.
- Kover : ajouter `be.mazipro.janaza.announcement.rules` et `be.mazipro.janaza.announcement.lifecycle` à la variante `rules`, seuils de 100 % en lignes et en branches.

## 5. `POST /api/v1/publisher/announcements` — publier (C1, C2, E1)

Route publisher (M2-15, section 4.1). `Content-Type: application/json`, 4 096 octets au plus, propriétés inconnues refusées.

### 5.1 Corps

```json
{
  "organizationId": "0192f0c4-…",
  "mosqueId": "0192f0c4-…",
  "prayerDate": "2026-12-03",
  "prayer": "DHUHR",
  "estimatedTime": "13:30",
  "gender": "FEMALE",
  "burial": { "kind": "CEMETERY", "cemeteryKey": "cimetiere-fictif-exemple" },
  "ceremonyLanguage": "ar",
  "consentName": true,
  "consentTextVersion": "2026-10-28",
  "deceasedName": "Fictif Exemple"
}
```

| Champ | Règle | Erreur (400, `errors[].parameter` : message fixe) |
| --- | --- | --- |
| `organizationId` | requis ; une ligne publisher **active** du compte pour cette organisation | `organizationId` : « not a publisher of this organization » (403 si le compte n'a aucune ligne active : refusé avant, par M2-15) |
| — | la ligne a `trusted_at` | **403** `/problems/publisher-not-confirmed`, détail « Make the test announcement with the team first » (E1) |
| `mosqueId` | requis ; organisation `MOSQUE` non retirée | `mosqueId` : « unknown mosque » |
| `prayerDate` | requis ; date ISO ; `today ≤ prayerDate ≤ today + 10`, `today` étant la date de Bruxelles à l'horloge injectée | `prayerDate` : « must be within the next 10 days » |
| `prayer` | requis ; `FAJR`, `DHUHR`, `JUMUA`, `ASR`, `MAGHRIB`, `ISHA` ; `JUMUA` seulement si `prayerDate` est un vendredi | `prayer` : « must be one of … » ; « JUMUA is only on Fridays » |
| `estimatedTime` | facultatif ; `HH:MM`, de 00:00 à 23:59 | `estimatedTime` : « must be HH:MM » |
| `gender` | requis ; `MALE` ou `FEMALE` (choisit la formule anonyme) | `gender` |
| `burial` | requis ; objet `{ kind }` : `UNKNOWN` seul ; `CEMETERY` avec `cemeteryKey` d'un cimetière `EXISTING` non retiré ; `REPATRIATION` avec `country` (ISO 3166-1 alpha-2, `Locale.getISOCountries()`) ; aucune autre propriété | `burial.kind`, `burial.cemeteryKey` : « unknown cemetery », `burial.country` |
| `ceremonyLanguage` | facultatif ; code ISO 639-1 en minuscules (`Locale.getISOLanguages()`) | `ceremonyLanguage` |
| `consentName` | facultatif, **faux par défaut** (C2) | `consentName` : booléen JSON |
| `consentTextVersion` | requis si et seulement si `consentName` est vrai ; doit valoir la version courante (`ConsentText.CURRENT_VERSION`, `"2026-10-28"`) | `consentTextVersion` : « is required with consentName » ; « unknown version » ; « must be absent without consentName » |
| `deceasedName` | facultatif ; refusé sans `consentName` (ADR 0003, point 4 : refus, pas d'effacement silencieux) ; requis avec `consentName` ; format de la section 5.3 | `deceasedName` : « requires consentName » ; « is required with consentName » ; « must be 2 to 80 letters, spaces, apostrophes, hyphens or periods, starting with a letter » |

- Toutes les erreurs de format et de référence sont renvoyées ensemble, dans un seul 400 (comme M2-14). **Aucune ne recopie une valeur reçue**, nom compris.
- Le corps est lu comme dans `ReportRequest` : les champs à valeur fermée sont validés avec les autres, une propriété inconnue n'est nommée que si elle ressemble à un nom de propriété.
- `toString()` du corps masque `deceasedName` (`<redacted>`).

### 5.2 Effets (une transaction, `AnnouncementTransitions.publish`)

1. Verrouiller la ligne publisher (`FOR SHARE`), vérifier qu'elle est active et confirmée à `:now`.
2. Générer `short_id` : 10 caractères base62 tirés d'un `SecureRandom`. En cas de collision (`announcement_short_id_key`), en tirer un autre, 3 fois au plus.
3. Générer le jeton de retrait : 16 octets d'un `SecureRandom`, encodés en base64url sans remplissage (22 caractères). Stocker son SHA-256 en hex.
4. `INSERT` avec `status = 'PUBLISHED'`, `created_at = published_at = :now`, `publisher_id`, `organization_type` de l'organisation, et les champs normalisés.
5. `audit_log` : `ANNOUNCEMENT_PUBLISHED`, acteur `PUBLISHER` (id de la ligne publisher), cible `ANNOUNCEMENT`, champs = noms des colonnes renseignées. Avec un nom : `consent_name`, `consent_text_version` et `deceased_display` y figurent, ce qui trace l'auteur et l'heure du consentement (R18).
6. Publier l'événement `AnnouncementEvent.Published(id)` (section 8).

Une violation d'une contrainte nommée est traduite en 400 sans valeur. Exemples : `announcement_name_format` → `deceasedName` ; `announcement_prayer_date_bound` → `prayerDate` (cas de la minuit) ; `announcement_burial_cemetery_key_fkey` → `burial.cemeteryKey`. Toute autre exception : le 500 sans détail de M2-14.

### 5.3 Normalisation et format du nom (API)

1. Normalisation Unicode NFC (un « é » décomposé devient la lettre composée, que la base accepte).
2. Tout espace Unicode (`\p{Zs}`, espace insécable compris) devient une espace ; les suites d'espaces deviennent une seule ; espaces de début et de fin retirées.
3. Format : 2 à 80 points de code ; une lettre (`\p{L}`) en premier ; ensuite des lettres, des espaces, `'`, `’`, `-`, `.`, et les signes diacritiques arabes (`\p{Mn}` du bloc U+0600–U+06FF). Aucun `\p{N}` (chiffre de toute écriture, chiffre romain), aucun caractère de contrôle ni de mise en forme (RLM, LRM, ZWJ). Tout le reste est refusé, jamais retiré en silence.
4. **Test de parité** : un corpus de noms acceptés par l'API (latin accentué, turc, arabe avec et sans harakat, ourdou, néerlandais à particules) est inséré en base sans violation de `announcement_name_format`. Une liste de refus (chiffres de cinq écritures, virgule, émoji, RLM) est refusée par les deux. Tous commencent par « Fictif ».

### 5.4 Réponse 201

En-tête `Location: /api/v1/publisher/announcements/{id}`, `Cache-Control: no-store`.

```json
{
  "announcement": {
    "id": "0192f0c4-…",
    "shortId": "AbCdEfGhIj",
    "status": "PUBLISHED",
    "organization": { "id": "0192f0c4-…", "type": "MOSQUE", "name": "Mosquée Fictif Exemple" },
    "mosque": { "id": "0192f0c4-…", "name": "Mosquée Fictif Exemple", "address": "Rue Fictive 1, 1000 Bruxelles" },
    "prayerDate": "2026-12-03",
    "prayer": "DHUHR",
    "estimatedTime": "13:30",
    "gender": "FEMALE",
    "burial": { "kind": "CEMETERY", "cemetery": { "key": "cimetiere-fictif-exemple", "name": "Cimetière Fictif d'exemple" }, "country": null },
    "ceremonyLanguage": "ar",
    "consentName": true,
    "deceasedName": "Fictif Exemple",
    "nameVisibleUntil": "2026-12-04T23:00:00Z",
    "expiresAt": "2026-12-09T23:00:00Z",
    "createdAt": "2026-12-01T10:30:00Z",
    "publishedAt": "2026-12-01T10:30:00Z",
    "correctedAt": null,
    "reviewedAt": null,
    "withdrawnAt": null,
    "withdrawnBy": null
  },
  "publicUrl": "https://janaza.invalid/AbCdEfGhIj",
  "withdrawalUrl": "https://janaza.invalid/retrait/q0Z8…"
}
```

- `withdrawalUrl` n'est renvoyé **qu'ici** (et à la régénération, M2-19). Le portail l'affiche une fois, avec la consigne de le remettre à la famille (ADR 0003, R7). Il n'est jamais journalisé.
- **Masquage (P2)** : `toString()` de la réponse et de la vue rend `<redacted>` pour `withdrawalUrl` et `deceasedName`.
- `publicUrl` et `withdrawalUrl` sont construits avec `janaza.public-base-url` (`JANAZA_PUBLIC_BASE_URL`, obligatoire, `https` en staging et en production ; `http://localhost:4321` en local et en e2e).
- `deceasedName` n'est présent que si `now < name_expires_at` (composant de la section 7).

### 5.5 Erreurs

| Cas | Statut | `type` |
| --- | --- | --- |
| Erreurs de format ou de référence (5.1) | 400 | `/problems/invalid-parameter` |
| Compte sans ligne publisher active | 403 | `/problems/forbidden` (M2-15) |
| Publisher non confirmé | 403 | `/problems/publisher-not-confirmed` |
| Corps de plus de 4 096 octets | 413 | `/problems/content-too-large` |
| `Content-Type` autre que JSON | 415 | `/problems/unsupported-media-type` |
| Pas de jeton | 401 | `/problems/unauthenticated` |

## 6. `POST /api/v1/publisher/announcements/test` — mode essai (E1)

- **Même corps et mêmes validations** que la publication, avec deux différences :
  - un publisher actif **sans** `trusted_at` y a droit (c'est son but) ;
  - un nom, s'il est donné, doit valoir `Fictif` ou commencer par `Fictif ` **dans tous les environnements**, production comprise (`deceasedName` : « must start with "Fictif" in test mode »). L'équipe fait l'essai avec un nom manifestement fictif (ADR 0003, point 5), et personne ne tape un vrai nom « pour voir ».
- **Effets** (une transaction) :
  - **aucune ligne `announcement`**, aucun événement, aucun signalement possible ;
  - `publisher.test_announcement_at = :now` (le dernier essai fait foi) ;
  - `audit_log` : `PUBLISHER_TEST_ANNOUNCEMENT`, acteur `PUBLISHER`, cible `PUBLISHER`, champs `{test_announcement_at}`.
- **Réponse 200** :

```json
{
  "testAnnouncementAt": "2026-12-01T10:12:00Z",
  "page": { "…": "la vue de la page publique (spec M2-21, section 4), comme si l'annonce était publiée maintenant, sans id ni shortId" },
  "notification": { "mosque": { "id": "0192f0c4-…", "name": "Mosquée Fictif Exemple" }, "prayer": "DHUHR", "prayerDate": "2026-12-03" }
}
```

- `notification` ne contient que ce que l'app mettra dans la notification (ADR 0004, point 5) : **jamais le nom**. Le texte est composé par le client dans sa langue.
- `page.nameVisibleUntil` et `page.expiresAt` viennent du calcul Kotlin de `announcement/rules`. Un test de parité le compare aux colonnes générées pour les dates du tableau de la section 2.1, changements d'heure compris.
- Le nom de l'essai n'est ni stocké, ni journalisé.

## 7. Composant unique des réponses (`AnnouncementViews`)

- Toute réponse qui porte une annonce est construite par `AnnouncementViews`, dans `announcement/rules` (ADR 0003, point 4). Ici : la vue publisher et l'aperçu de l'essai. En M2-21 : le flux public, la page et la vue admin.
- **Nom** : renvoyé seulement si `deceased_display` n'est pas nul **et** `now < name_expires_at`, quel que soit le passage du job.
- **Échéances** : `nameVisibleUntil` et `expiresAt` sont toujours renvoyées. Aucun client ne les recalcule.
- `now` vient de l'horloge injectée, passée en paramètre (fonction pure, testée aux bornes : `name_expires_at` moins 1 seconde, égal, plus 1 seconde).

## 8. Événements de domaine : la couture de la diffusion

- `AnnouncementTransitions` publie, dans la transaction, un `AnnouncementEvent` (interface scellée) :
  - `Published` (cette tâche) ;
  - `Updated` (avec le genre de modification : `CORRECTION`, `POSTPONEMENT` ou `NAME_SPELLING`), `Anonymised` et `Withdrawn` (M2-18, M2-19) ;
  - aucun événement pour la fin du nom ni pour l'expiration : l'app applique elle-même les échéances (ADR 0004, point 11), et M2-32 ajoutera une étape au job pour supprimer les lignes `delivery` (spec M2-20, section 6).
- Chaque événement porte l'UUID de l'annonce seulement.
- **Aucun écouteur dans ce sprint**, hors des tests qui vérifient la publication des événements.
  - M2-32 écoutera après validation de la transaction, avec son passage de rattrapage de 30 secondes fondé sur l'état en base (ADR 0004, point 2).
  - M2-38 écoutera `Withdrawn`, `Anonymised` et la révocation d'un publisher pour le fichier de rejeu (spec M2-20, section 7).
- Le drapeau `ANNOUNCEMENT_BROADCAST_ENABLED` arrive avec M2-32 : tant qu'aucun code de diffusion n'existe, il n'a rien à garder.

## 9. Tests (tester vérifie)

**Backend** (`announcement/`, Testcontainers, horloge fixe ; noms `Fictif …`) :
- **Migration** (`AnnouncementTableTests`) : un test par ligne des tableaux de la section 2.1, plus les changements d'heure. Chaque violation est provoquée avec un nom fictif unique (« Fictif Contrainte »). L'exception reçue par le code ne contient ni « Failing row » ni ce nom (ADR 0003, point 1).
- **Garde hors production** : la contrainte existe sous `JANAZA_ENVIRONMENT=test` ; le customizer n'ajoute pas `db/nonprod` en `production` (test unitaire).
- **Démarrage refusé** (P4, tests unitaires de la validation des propriétés) :
  - sans `JANAZA_ENVIRONMENT` ;
  - `production` avec `janaza-test` ou avec `janaza-staging` ;
  - `staging` avec `janaza-prod` ;
  - `local` avec `janaza-prod` ;
  - `e2e` avec `JANAZA_PUBLIC_BASE_URL=https://janaza.invalid` ;
  - `production` avec `http://localhost:4321`.
- **Déclencheur (P7)** : un test par cas du second passage de la section 2.1 (version du texte, `published_at`, autre publisher, `publisher_id` à `NULL`).
- **Audit** : `AuditAction` reste égale à la liste de `audit_log_action_check` ; chaque `AuditField` d'`ANNOUNCEMENT` et de `REPORT` existe dans sa table.
- `C2 publishes anonymously by default` : sans `consentName`, `deceased_display` nul, `consent_name` faux.
- `C2 refuses a name without consent` : 400 sur `deceasedName`, rien d'écrit, la valeur n'est pas dans la réponse.
- `C1 publishes with a consented name` : ligne, audit avec `deceased_display` dans les champs et sans la valeur, `consent_text_version = "2026-10-28"`.
- Chaque erreur de la section 5.1, et plusieurs erreurs indépendantes dans un seul 400.
- `prayerDate` : `today` et `today + 10` acceptés, `today - 1` et `today + 11` refusés, avec une horloge à 23 h 30 UTC (déjà le lendemain à Bruxelles), en hiver et en été.
- `E1 refuses a real announcement from a publisher without trusted_at` : 403 `/problems/publisher-not-confirmed`, aucune ligne.
- `E1 test mode writes no announcement` : `count(*)` d'`announcement` inchangé, `test_announcement_at` posé, une ligne d'audit, aucun événement, `notification` sans clé `deceasedName`. Refus d'un nom non fictif en mode essai, y compris avec `JANAZA_ENVIRONMENT=production` (test unitaire du validateur).
- `short_id` : 10 caractères base62 ; collision simulée (générateur injecté) → nouvel essai ; trois collisions → 500 sans détail.
- Jeton de retrait : 22 caractères base64url dans `withdrawalUrl`, empreinte SHA-256 en base, jeton absent des journaux capturés.
- **Journaux** (P2) : au niveau `TRACE` racine, ni « Fictif Journal-Secret » ni le jeton n'apparaissent dans les journaux d'une publication réussie (réponse 201 avec `withdrawalUrl` comprise), d'un 400 ou d'une violation de contrainte.
- Parité de la section 5.3 et parité des échéances (section 6).
- Kover : 100 % sur `announcement.rules` et `announcement.lifecycle`.

**`OpenApiDocumentTests`** :
- Ajouter les deux routes ; elles portent `bearerAuth` et documentent 400, 401, 403, 413 et 415.
- La description de `deceasedName` dit « only with consentName; never shown in notifications; erased the day after the prayer ».

**e2e** (`e2e/tests/api/announcements-publish.spec.ts`) :
- Un publisher confirmé par les fixtures publie une annonce anonyme, puis une annonce nommée « Fictif <lettres aléatoires> » ; les deux réponses sont vérifiées.
- Un publisher non confirmé reçoit 403. Le mode essai répond 200 et pose `test_announcement_at`, sans ligne d'annonce (requête SQL).
- Le faux FCM n'a reçu aucun message après ces publications : la diffusion est coupée.

## 10. Hors périmètre

- Brouillons enregistrés (`DRAFT`) : la base accepte l'état, mais aucune route ne le crée en V1. La publication suit la soumission (ADR 0003, point 5).
- Corrections, report, anonymisation, retraits : M2-18 et M2-19. Lecture et modération : M2-21. Expiration et purge : M2-20.
- Diffusion, `device`, `delivery`, FCM, Brevo : M2-32 et M2-33.
- Le texte de la case de consentement et sa traduction : L-01 (FR) et relecteurs humains (NL, AR, TR). L'API ne connaît que la version.
