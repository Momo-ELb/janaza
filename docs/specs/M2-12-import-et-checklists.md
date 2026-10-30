# M2-12 — Import du contenu au déploiement et `GET /api/v1/checklists/{region}/{destination}`

- **Tâche** : M2-12 (1 DJ). Agents : `backend-dev` (import, endpoint, Kover), `devops` (image et Compose), `tester` (e2e).
- **Exigences** : A1, A2, A4, A5, A6, N4, N10, N11, N17, ADR 0006 (points 6 à 8 et amendement du 2026-10-29), ADR 0008, `CLAUDE.md` (sélection des checklists couverte à 100 %).
- **Dépend de** : M2-09 et M2-10 (tables), M2-11 (lecture et validation du contenu), et le lot « problèmes par défaut » de M2-13 (section 8 de sa spec), à livrer en premier : il ne dépend d'aucune table, et le paramètre `lang` absent doit déjà répondre avec le `type` de l'API.
- **Point de revue repris** (revue `tech-lead` du sprint 1) : Kover avec des seuils par paquet de règles, pas un pourcentage global ; `mavenCentral()` dans `pluginManagement`.

Base `/api/v1`, JSON en camelCase, types stricts, énumérations par leur nom, dates ISO, erreurs RFC 9457 : conventions de StageKamp (`StageKamp/docs/specs/M1-07-api.md`, en-tête).

## 1. Embarquer le contenu dans l'image (devops, backend-dev)

ADR 0006, point 6 : « le contenu est copié dans l'image du backend au build ».

- **Gradle** : `processResources` copie `../content/checklists/**`, `../content/directory/**` et `../content/schema/*.schema.json` dans `content/` du classpath. Le jar porte donc le contenu de son commit ; un rollback réimporte celui de l'image précédente.
- **Image** : le contexte de build devient la racine du dépôt.
  - `infra/compose.yaml` : `build: { context: .., dockerfile: backend/Dockerfile, args: { GIT_COMMIT: "${GIT_COMMIT:-}" } }`.
  - `backend/Dockerfile` : `WORKDIR /workspace/backend`, les `COPY` prennent le préfixe `backend/`, plus `COPY content /workspace/content`. `ARG GIT_COMMIT` puis `ENV GIT_COMMIT=$GIT_COMMIT` dans l'image finale.
  - Un `.dockerignore` à la racine n'envoie que `backend/` (sans `build/` ni `.gradle/`) et `content/checklists`, `content/directory`, `content/schema`.
  - `infra/bootstrap.sh` exporte `GIT_COMMIT=$(git rev-parse HEAD)` quand le dépôt est un dépôt git ; sinon la valeur reste vide.
- **CI** : `e2e.yml` ajoute `content/**` à ses `paths` (`backend.yml` l'a déjà, M2-11).

**Configuration** (`application.yaml`, préfixe `janaza.content`) :

| Propriété | Variable | Défaut | Rôle |
| --- | --- | --- | --- |
| `location` | `JANAZA_CONTENT_LOCATION` | `classpath:content/` | Racine du contenu (les tests pointent vers leurs cas) |
| `serve-drafts` | `JANAZA_CONTENT_SERVE_DRAFTS` | `false` | Sert aussi `DRAFT` et `IN_REVIEW`. `true` en local, en e2e et en staging (écrit par `bootstrap.sh`), jamais en production (ADR 0006, point 6) |
| `git-commit` | `GIT_COMMIT` | vide | Commit enregistré dans `content_import` ; vide → `NULL` |

Le code partagé de M2-11 lit une liste de fichiers (chemin relatif, octets), qu'elle vienne d'un dossier (`validateContent`) ou du classpath (import).

## 2. Migration `V5__create_checklist_and_content_import.sql`

```sql
-- Content imported from content/ at startup (ADR 0006, point 6; M2-12). Public content only: no personal data.

-- One row per file and per import that changed something for it: imported (new revision), withdrawn (file deleted),
-- or rejected (invalid: nothing of the import was applied). An unchanged file writes nothing.
CREATE TABLE content_import (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    path        text NOT NULL CHECK (path ~ '^(checklists|directory/(cemeteries|consulates|authorities))/[a-z0-9-]+\.yaml$'),
    kind        text NOT NULL CHECK (kind IN ('CHECKLIST', 'CEMETERY', 'CONSULATE', 'AUTHORITY')),
    content_key text NOT NULL CHECK (content_key ~ '^[a-z0-9]+(-[a-z0-9]+)*$' AND char_length(content_key) <= 60),
    result      text NOT NULL CHECK (result IN ('IMPORTED', 'WITHDRAWN', 'REJECTED')),
    sha256      text CHECK (sha256 ~ '^[0-9a-f]{64}$'),
    revision    integer CHECK (revision >= 1),
    -- Rejected files only: "<JSON pointer> [<rule>]" as validateContent prints them, never a value.
    errors      text[],
    git_commit  text CHECK (git_commit ~ '^[0-9a-f]{7,40}$'),
    imported_at timestamptz NOT NULL,
    -- "errors IS NOT NULL AND ...": cardinality(NULL) > 0 is NULL, which a CHECK would accept.
    CONSTRAINT content_import_result_fields CHECK (CASE result
        WHEN 'IMPORTED' THEN sha256 IS NOT NULL AND revision IS NOT NULL AND errors IS NULL
        WHEN 'WITHDRAWN' THEN sha256 IS NULL AND revision IS NULL AND errors IS NULL
        ELSE sha256 IS NOT NULL AND revision IS NULL AND errors IS NOT NULL AND cardinality(errors) > 0 END)
);

CREATE UNIQUE INDEX content_import_revision_unique ON content_import (path, revision) WHERE result = 'IMPORTED';
-- A rejected file is recorded once, not at every restart.
CREATE UNIQUE INDEX content_import_rejected_once ON content_import (path, sha256) WHERE result = 'REJECTED';
-- The import reads the last state of each path.
CREATE INDEX content_import_path_idx ON content_import (path, imported_at);

-- Checklists of the 72 hours (A1, A2, N11), one per region and destination, never edited in the database.
CREATE TABLE checklist (
    region       text NOT NULL CHECK (region IN ('BRUSSELS', 'WALLONIA', 'FLANDERS')),
    destination  text NOT NULL CHECK (destination IN ('BURIAL_BE', 'REPATRIATION_MA', 'REPATRIATION_TR', 'REPATRIATION_OTHER', 'UNDECIDED')),
    status       text NOT NULL CHECK (status IN ('DRAFT', 'IN_REVIEW', 'PUBLISHED')),
    revision     integer NOT NULL CHECK (revision >= 1),
    -- The validated file as in the YAML (reviewers, retired_step_ids, summary, steps): the API builds its answer from it.
    content      jsonb NOT NULL CHECK (jsonb_typeof(content) = 'object'),
    sha256       text NOT NULL CHECK (sha256 ~ '^[0-9a-f]{64}$'),
    imported_at  timestamptz NOT NULL,
    withdrawn_at timestamptz,
    PRIMARY KEY (region, destination)
);
```

Vérifié le 2026-10-29 sur `postgis/postgis:18-3.6` (V1 à V5 appliquées ; doublon de rejet, doublon de révision, chemin `../etc/passwd`, statut en minuscules refusés). Pas de `expires_at` ni de `purged_at` : ni nom de personne ni donnée personnelle (les relecteurs sont des organisations).

## 3. L'import

**Quand** : un `ApplicationRunner`, au démarrage. Spring Boot ne passe la sonde de disponibilité (`/actuator/health/readiness`) à `UP` qu'après les runners : le healthcheck de Compose attend donc la fin de l'import.

**Algorithme** :
1. Lire tous les fichiers sous `janaza.content.location` et calculer le SHA-256 de leurs octets.
2. Lire le dernier état de chaque chemin dans `content_import` (dernière ligne `IMPORTED` ou `WITHDRAWN`).
3. **Rien n'a changé** (mêmes chemins, mêmes empreintes) : fin, aucune écriture. C'est l'idempotence.
4. **Valider tout le contenu** avec la fonction de M2-11, sans `--base`.
   - Au moins une erreur : **rien n'est appliqué**. Pour chaque fichier en erreur, une ligne `REJECTED` (empreinte, erreurs sans valeur), écrite une seule fois par couple (chemin, empreinte) (`ON CONFLICT DO NOTHING`). Un journal `ERROR` sans contenu : « Content import rejected: 1 invalid file(s), previous content kept », puis un `ERROR` par fichier avec son chemin et ses règles. Le backend **démarre quand même**, avec le contenu précédent (amendement du 2026-10-29 de l'ADR 0006).
5. **Sinon, une transaction** sous verrou consultatif (`pg_advisory_xact_lock`, constante dédiée, documentée à côté de celles du job horaire), dans cet ordre pour respecter les clés étrangères :
   1. autorités, puis consulats → `organization` (`managed_by = CONTENT`), par `content_key` ;
   2. cimetières → `cemetery`, par `key` ;
   3. checklists → `checklist`, par (`region`, `destination`) ;
   4. pour chaque fichier nouveau ou modifié : `revision` = dernière révision `IMPORTED` du chemin + 1 (1 pour un nouveau fichier), `withdrawn_at = NULL`, `imported_at = now()`, et une ligne `IMPORTED` ;
   5. pour chaque fichier supprimé : `withdrawn_at = now()` sur sa ligne, sans la supprimer (des annonces et des signalements peuvent la citer), et une ligne `WITHDRAWN` ;
   6. `git_commit` sur chaque ligne écrite.
6. Journal `INFO` : « Content import: 3 imported, 1 withdrawn, 12 unchanged (commit abc1234) ». Aucun contenu.

**Correspondance des champs** : section 6 de la spec M2-09 et M2-10. `on_call` d'une fiche de contenu = au moins un numéro `always_open`. `checklist.content` = le fichier validé entier.

**Ce que l'import ne fait jamais** : toucher une organisation `BACKOFFICE` ; supprimer une ligne ; écrire hors de sa transaction (sauf les lignes `REJECTED`) ; journaliser une valeur du contenu.

**Rollback** : l'image précédente porte son propre contenu. Ses fichiers ont d'autres empreintes que la dernière importation : ils sont réimportés avec une **révision plus grande**. Une révision ne recule jamais ; l'app traite toute révision différente comme nouvelle.

## 4. `GET /api/v1/checklists/{region}/{destination}` (A1, A2, A4, A5, A6, N10, N11)

**Paramètres** :
- `region` (chemin) : `BRUSSELS`, `FLANDERS` ou `WALLONIA`.
- `destination` (chemin) : `BURIAL_BE`, `REPATRIATION_MA`, `REPATRIATION_TR`, `REPATRIATION_OTHER` ou `UNDECIDED`.
- `lang` (requête, **obligatoire**) : `FR`, `NL`, `AR` ou `TR`, comme `account.language` (ADR 0003). Obligatoire pour qu'un oubli du client ne serve pas du français à une famille arabophone sans qu'on le voie.

**200** :

```json
{
  "region": "BRUSSELS",
  "destination": "BURIAL_BE",
  "revision": 3,
  "status": "PUBLISHED",
  "lang": "AR",
  "fallback": true,
  "reviewers": [
    { "id": "pf-fictif-2027-01", "type": "FUNERAL_HOME", "name": "Pompes funèbres Fictif", "reviewedAt": "2027-01-15" },
    { "id": "mosquee-fictif-2027-01", "type": "MOSQUE", "name": "Mosquée Fictif", "reviewedAt": "2027-01-18" }
  ],
  "oldestVerifiedAt": "2026-10-28",
  "stale": false,
  "steps": [
    {
      "id": "exemple-declaration-commune",
      "moment": "WITHIN_24H",
      "deathPlaces": ["HOSPITAL", "HOME", "OTHER"],
      "title": { "text": "Exemple : déclarer le décès à la commune", "lang": "FR" },
      "details": null,
      "who": { "text": "…", "lang": "FR" },
      "where": { "text": "…", "lang": "FR" },
      "documents": [ { "role": "BRING", "text": { "text": "…", "lang": "FR" } } ],
      "cost": { "kind": "FREE", "minEur": null, "maxEur": null, "note": null },
      "duration": null,
      "calls": [
        { "kind": "COMMUNE", "organizationId": null, "cemeteryKey": null },
        { "kind": "COMMUNE", "organizationId": "0192f0c4-…", "cemeteryKey": null }
      ],
      "sources": [ { "label": "Exemple de page régionale", "url": "https://www.example.org/page-regionale" } ],
      "verifiedAt": "2026-10-28",
      "stale": false,
      "toVerify": { "ask": { "kind": "COMMUNE", "organizationId": null, "cemeteryKey": null } },
      "reviewedBy": ["pf-fictif-2027-01", "mosquee-fictif-2027-01"]
    }
  ],
  "summary": {
    "delay": { "text": { "text": "…", "lang": "FR" }, "sources": [], "verifiedAt": "2026-10-28", "stale": false, "toVerify": null },
    "cost": { "cost": { "kind": "UNKNOWN", "minEur": null, "maxEur": null, "note": { "text": "…", "lang": "FR" } }, "sources": [], "verifiedAt": "2026-10-28", "stale": false, "toVerify": null },
    "documents": { "items": [ { "role": "RECEIVE", "text": { "text": "…", "lang": "FR" } } ], "sources": [], "verifiedAt": "2026-10-28", "stale": false, "toVerify": null },
    "attendance": { "text": { "text": "…", "lang": "FR" }, "sources": [], "verifiedAt": "2026-10-28", "stale": false, "toVerify": null },
    "reviewedBy": ["pf-fictif-2027-01", "mosquee-fictif-2027-01"]
  },
  "comparison": null
}
```

(`sources` est abrégé à `[]` dans le summary de l'exemple ; il n'est jamais vide en réalité.)

- Un texte est toujours `{ text, lang }` : `lang` dit la langue réellement servie. Le client isole un texte dont la langue diffère de l'interface (FSI/PDI, ADR 0008, point 6).
- Les noms officiels (`reviewers[].name`) et les libellés de source ne sont pas traduits : ils s'affichent tels quels.
- `summary` est `null` pour `UNDECIDED` ; `comparison` est `null` pour les autres destinations. Pour `UNDECIDED` :

```json
"comparison": [
  { "destination": "BURIAL_BE", "revision": 3, "status": "PUBLISHED", "reviewers": [ … ], "summary": { … } },
  { "destination": "REPATRIATION_MA", "revision": 1, "status": "PUBLISHED", "reviewers": [ … ], "summary": { … } }
]
```

**Erreurs** :

| Cas | Statut | `type` | `errors` |
| --- | --- | --- | --- |
| `region` ou `destination` inconnue | 400 | `/problems/invalid-parameter` | `region` ou `destination` : « must be one of … » |
| `lang` absent | 400 | `/problems/invalid-parameter` | `lang` : « is required » (lot de M2-13) |
| `lang` inconnu (`EN`, `fr`) | 400 | `/problems/invalid-parameter` | `lang` : « must be one of FR, NL, AR, TR » |
| Aucune checklist servable (absente, retirée, ou brouillon en production) | 404 | `/problems/not-found` | détail fixe « No checklist for this region and destination », le même dans tous les cas, pour ne pas révéler un brouillon |
| Méthode autre que `GET`/`HEAD` | 405 | `/problems/method-not-allowed` | en-tête `Allow` (lot de M2-13) |
| `Accept` sans JSON | 406 | `/problems/not-acceptable` | (lot de M2-13) |

**Cache** (ADR 0006, amendement du 2026-10-29) :
- 200 : `ETag` fort calculé sur le corps (`ShallowEtagHeaderFilter` de Spring, enregistré sur les routes publiques de contenu : `/api/v1/checklists/*`, `/api/v1/organizations`, `/api/v1/organizations/*`, `/api/v1/cemeteries`, `/api/v1/cemeteries/*`, `/api/v1/communes`) et `Cache-Control: no-cache`.
- `If-None-Match` égal : 304 sans corps. L'app revalide à chaque ouverture et ne retélécharge que ce qui a changé.
- Les problèmes n'ont ni `ETag` ni `Cache-Control` (comme aujourd'hui, `UnknownRoutesTests`).
- La langue est dans l'URL (`lang`) : pas de `Vary`.

**Hors ligne** (N4) : à la première ouverture, l'app télécharge les cinq destinations de sa région dans sa langue et les garde (SQLDelight). Elle recalcule `stale` hors ligne avec la date du téléphone (ADR 0006, point 8). 404 = « pas encore disponible ».

## 5. Règles de sélection (100 %)

Fonctions pures dans le paquet `be.mazipro.janaza.content.rules`, sans Spring ni base : le contrôleur et le dépôt ne font que charger les lignes et appeler ces fonctions. Ce paquet est couvert à 100 % (section 6).

| Règle | Énoncé |
| --- | --- |
| S1 — servable | Une checklist est servable si `withdrawn_at IS NULL` et (`status = PUBLISHED` ou `serve-drafts`). |
| S2 — introuvable | (région, destination) sans ligne servable → 404, même détail dans tous les cas. |
| S3 — langue | Pour un texte et la langue demandée L : L = FR → le FR ; sinon la traduction L si son statut est `relu` ; sinon le FR. `a_relire` n'est jamais servi, dans aucun environnement (ADR 0008 : les ressources ne reçoivent que les textes relus). Le texte renvoyé porte la langue servie. |
| S4 — repli signalé | `fallback` = L ≠ FR et au moins un texte de la réponse (étapes, summary, comparison) est servi en FR. |
| S5 — fraîcheur | `today` = date à Bruxelles de l'horloge injectée. Une règle est `stale` si `today > verified_at + 180 jours`. Le rappel interne `today > verified_at + 90 jours` est défini dans le même composant (avertissement de `validateContent`, puis tableau de bord admin de M2-36) mais n'est pas renvoyé par l'API publique. |
| S6 — agrégat | `oldestVerifiedAt` = la plus ancienne `verified_at` de la réponse (étapes, critères du summary et de la comparison) ; `stale` du niveau checklist = au moins une règle `stale`. |
| S7 — relecteurs | `reviewers` dans l'ordre du fichier ; `reviewedBy` de chaque étape et du summary tels quels (N11, « Relu par … »). |
| S8 — comparatif | Pour `UNDECIDED` : les autres checklists **servables** de la même région, dans l'ordre `BURIAL_BE`, `REPATRIATION_MA`, `REPATRIATION_TR`, `REPATRIATION_OTHER`, chacune avec sa révision, son statut, ses relecteurs et son summary. Liste vide si aucune. Pas de tri par score ni de recommandation (A6, N12). |
| S9 — appels | `calls[]` et `toVerify.ask` : sans `key`, `organizationId` et `cemeteryKey` sont `null` (l'app choisit dans l'annuaire). Avec `key` : `organizationId` de l'organisation active de ce `content_key`, ou `cemeteryKey` du cimetière actif de cette clé ; `null` si la fiche n'existe plus (impossible après une validation réussie, mais journalisé en `WARN` avec la clé, qui est publique). |
| S10 — étapes | Ordre du fichier. `deathPlaces` absent → `[HOSPITAL, HOME, OTHER]`. Le serveur ne filtre pas par lieu du décès : l'app le fait (A1). |

## 6. Kover (point de revue du sprint 1)

- `backend/settings.gradle.kts` :

  ```kotlin
  pluginManagement {
      repositories {
          mavenCentral() // Kover 0.9.11 is only published there
          gradlePluginPortal()
      }
  }
  ```

- `backend/build.gradle.kts` : plugin `org.jetbrains.kotlinx.kover` 0.9.11, figé dans `docs/VERSIONS.md`.
- Une vérification **par paquet de règles**, pas de seuil global : pour `be.mazipro.janaza.content.rules`, 100 % des lignes et 100 % des branches. Mise en œuvre suggérée (à ajuster à l'API exacte de la 0.9.11) : une variante de rapport `rules` qui inclut la variante `jvm`, filtrée sur ce paquet, avec une règle de vérification à deux bornes (`LINE`, `BRANCH`) ; `tasks.check` dépend de sa tâche de vérification.
- Les paquets de règles suivants (expiration et anonymisation des annonces, M2-20) ajoutent leur propre règle, sur le même modèle.
- La PR montre une fois que la vérification échoue sur une branche non couverte (ligne retirée d'un test), puis passe.

## 7. Tests (tester vérifie)

**Règles (unitaires, `content/rules`, 100 %)** :
- S3 : FR demandé → FR sans repli ; NL `relu` → NL ; NL `a_relire` → FR ; NL `a_traduire` → FR ; AR `relu` → AR ; TR `a_traduire` → FR.
- S4 : `fallback` faux quand tout est servi dans la langue ; vrai si un seul texte (y compris dans `comparison`) retombe en FR ; toujours faux pour `lang=FR`.
- S5 : vérifiée il y a 180 jours → pas `stale` ; 181 jours → `stale` ; idem 90 et 91 jours pour le rappel interne ; horloge à 2027-04-26T22:30:00Z (déjà le 27 avril à Bruxelles) et à 2027-10-30T23:30:00Z (après le passage à l'heure d'hiver).
- S1 et S2 : `PUBLISHED` servable avec et sans `serve-drafts` ; `DRAFT` et `IN_REVIEW` seulement avec ; retirée jamais.
- S8 : exclut `UNDECIDED` elle-même, les brouillons sans `serve-drafts`, les retirées et les autres régions ; ordre fixe ; liste vide.
- S6, S7, S9, S10 : agrégats, relecteurs, résolution des clés (présente, retirée → `null`), lieux par défaut.

**Import (Testcontainers, cas de `content-cases/` de M2-11)** :
- Premier import : lignes créées, révision 1, une ligne `IMPORTED` par fichier, `git_commit` enregistré (et `NULL` quand la propriété est vide).
- Deuxième import identique : aucune écriture (nombre de lignes de `content_import` et `imported_at` inchangés).
- Un fichier modifié : révision 2 pour lui seul.
- Un fichier supprimé : `withdrawn_at` posé, ligne `WITHDRAWN`, ligne cible conservée ; la checklist répond 404, le cimetière disparaît des listes de M2-13.
- Fichier réajouté : révision suivante, `withdrawn_at` remis à `NULL`.
- A → B → A (rollback) : révision 3, contenu A.
- Un fichier invalide parmi des modifications valides : rien d'appliqué, une ligne `REJECTED` pour lui seul ; un redémarrage n'en ajoute pas d'autre ; le backend démarre ; les journaux contiennent le chemin et la règle, jamais le texte (un cas contient le marqueur `Fictif-Contenu-Secret` dans un texte : absent des journaux).
- Une autorité et le cimetière qui la cite, ajoutés ensemble : importés. Un appel de checklist vers un consulat : `organizationId` résolu.
- Une organisation `BACKOFFICE` existante n'est jamais modifiée par l'import.
- Deux imports en parallèle : le second attend le verrou ; état final cohérent, pas de doublon.
- Le contenu réel du dépôt s'importe sans `REJECTED`.

**API (MockMvc)** :
- 200 avec la forme de la section 4, en camelCase, pour un cas avec traductions mélangées ; `lang` et `fallback`.
- `serve-drafts=false` : `DRAFT` → 404, même détail qu'une destination absente ; `serve-drafts=true` : 200 avec `status: DRAFT`.
- Erreurs 400 de la section 4 ; 405 sur `POST` ; 406 avec `Accept: application/xml`.
- `ETag` présent, `Cache-Control: no-cache` ; `If-None-Match` égal → 304 sans corps ; `ETag` différent pour `lang=FR` et `lang=NL` ; pas d'`ETag` sur un 404 ; `HEAD` répond comme `GET` sans corps.
- `UNDECIDED` : `comparison` composé selon S8, `summary` nul.

**`OpenApiDocumentTests`** :
- `lists every api v1 endpoint` : l'ensemble attendu contient `GET /api/v1/checklists/{region}/{destination}`.
- Nouveau test : **aucune opération d'écriture** (`POST`, `PUT`, `PATCH`, `DELETE`) sous `/api/v1/checklists`, `/api/v1/cemeteries`, `/api/v1/organizations` et `/api/v1/communes` (ADR 0006, point 7). Les routes d'écriture du back-office (M2-27) seront sous `/api/v1/admin/`.
- Nouveau test : chaque `GET` de ces chemins documente une réponse 304 et l'en-tête `ETag` de sa réponse 200.
- `lang` est documenté obligatoire, avec ses quatre valeurs.

**e2e (`e2e/tests/api/checklists.spec.ts`)** :
- Données : une checklist insérée en SQL pour une région sans contenu réel (`WALLONIA`), dont `sha256` commence par `e2e0` ; le nettoyage de `e2e/support/db.ts` supprime les lignes `checklist` dont `sha256 LIKE 'e2e0%'`. La pile e2e tourne avec `serve-drafts=true`.
- 200 avec un texte NL `relu` et un texte NL `a_relire` : le second revient en FR, `fallback: true`.
- `stale` d'une étape vérifiée il y a 200 jours (date calculée par le test).
- 304 avec `If-None-Match`.
- 400 sans `lang`, avec `lang=EN`, avec `region=XX` ; 404 pour une destination absente ; 405 sur `POST`.
- Contenu réel : quand `content/checklists/bxl-inhumation.yaml` existe (M1-01), `GET /api/v1/checklists/BRUSSELS/BURIAL_BE?lang=FR` répond 200 ; le test est ignoré tant que le fichier n'existe pas.

## 8. Hors périmètre

- Le contenu (M1-01, M1-02) et l'export lisible pour les partenaires.
- L'écran de l'app, le filtrage par lieu du décès et le cache hors ligne (M3-03 à M3-05).
- Les compteurs de checklists commencées et terminées (F4, ADR 0003) et le partage (M3-06).
- L'état des imports dans l'admin (M2-28) : il lira `content_import`.
- Une liste des checklists disponibles (`GET /api/v1/checklists`) : inutile tant que les cinq destinations sont connues de l'app ; un 404 suffit.

## Amendement du 2026-10-29 (décision du fondateur)

`serve-drafts` peut valoir `true` en production pendant la bêta fermée uniquement (ADR 0006, amendement du 2026-10-29). Rien ne change dans le backend : la réponse porte déjà `status`. L'app (M3-04) affiche un bandeau « Version en cours de relecture » pour tout statut autre que `PUBLISHED`. La liste de lancement (M3-14) vérifie que la valeur est `false` en production.

## Amendement du 2026-10-29 (revue tech-lead)

1. Les relecteurs (N11) ne sont nommés qu'avec leur accord écrit (décision du fondateur du 2026-10-29) : chaque relecteur porte `name_public` (booléen, `false` par défaut). L'API renvoie `name: null` quand il vaut `false`, et l'app affiche « Relu par une mosquée et une pompe funèbre partenaires ». Le schéma de checklist et ADR 0006 suivent.
2. L'import compare aussi une **version du format d'import** (constante incrémentée à chaque changement de correspondance) et l'empreinte des schémas. Quand l'une change, tous les fichiers sont traités comme modifiés.
3. Un import qui retirerait toutes les checklists d'un coup est refusé, sauf propriété explicite `janaza.content.allow-withdraw-all-checklists=true`.
4. Une erreur ou un 406 ne porte jamais `Cache-Control` ni `ETag`.
5. Les tests du backend n'importent pas `infra/.env` ; `serve-drafts` y vaut `false` sauf dans les tests qui le règlent eux-mêmes.

## Mise en œuvre de l'amendement du 2026-10-29 (commit du 2026-10-30)

- `Cache-Control: no-cache` est posé par le filtre d'ETag, seulement sur les réponses 2xx éligibles et sur le 304 qui en découle ; aucune erreur ne porte `Cache-Control` ni `ETag`.
- La version du format d'import et l'empreinte des schémas sont enregistrées sur les lignes `IMPORTED` de `content_import` (V7). Au premier démarrage après V7, tous les fichiers sont réimportés une fois et chaque révision augmente de 1.
- `reviewers[].name` vaut `null` sauf si le fichier porte `name_public: true`.
