# M2-14 — Signalements : `POST /api/v1/reports`

- **Tâche** : M2-14 (0,5 DJ). Agents : `backend-dev`, `tester` (e2e), `devops` (une ligne du workflow e2e). **Revue `privacy-officer` obligatoire** : le commentaire est un texte libre qui peut contenir un nom (`CLAUDE.md`, ADR 0003, manque 6).
- **Exigences** : B6 (signalement en 2 taps sur chaque fiche), C6 (demandes de retrait, plus tard), F3, N7, N16, ADR 0003 (points 1, 2 « report » et 7), ADR 0005 (point 3).
- **Dépend de** : M2-09 et M2-10 (tables visées), lot « problèmes par défaut » de M2-13 (415).
- **Reprise de StageKamp** (ADR 0001) : `report/` (`ReportController`, `ReportRequest`, `ReportService`, `ReportRateLimiter`, `ReportWebConfiguration`), `V8__create_report.sql` et `V9__harden_report.sql`, et les règles de `StageKamp/docs/legal/e1-signalements.md`.

## 1. Périmètre

- Signalement anonyme d'une fiche de l'annuaire (organisation ou cimetière), en deux taps : ouvrir « Signaler une erreur », choisir le type. Le commentaire est facultatif.
- La table et le contrat acceptent déjà les cibles et les types des annonces (C6, ADR 0003), pour que M2-16 à M2-21 n'aient qu'à brancher l'annonce. Avant M2-16, un `announcementId` est toujours « inconnu ».
- Le gestionnaire des exceptions inattendues (500 sans détail) et `logServerErrorDetail=false` (ADR 0003, point 1) : c'est la première table où entre un texte libre, et une violation de contrainte recopierait la ligne, commentaire compris, dans le message d'erreur.

## 2. Migration `V6__create_report.sql`

```sql
-- Error reports (B6) on a directory entry, and later on an announcement (C6, ADR 0003). Anonymous, as in StageKamp:
-- no IP address, user agent, account or device is stored. The comment is free text that may hold a name: it is set
-- to NULL at expires_at by the hourly job (M2-20), and the row is deleted 12 months after its creation (ADR 0003, point 7).
CREATE TABLE report (
    id              uuid PRIMARY KEY DEFAULT uuidv7(),
    organization_id uuid REFERENCES organization (id) ON DELETE CASCADE,
    cemetery_key    text REFERENCES cemetery (key) ON DELETE CASCADE,
    -- Foreign key to announcement added with that table (M2-16).
    announcement_id uuid,
    type            text NOT NULL CHECK (type IN ('WRONG_INFO', 'CLOSED', 'WRONG_CONTACT', 'OTHER',
                                                  'WITHDRAWAL_REQUEST', 'NAME_WITHOUT_CONSENT', 'FALSE_ANNOUNCEMENT')),
    -- Trimmed by the API; a blank comment is stored as NULL.
    comment         text CHECK (char_length(comment) <= 500 AND btrim(comment) <> ''),
    status          text NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING', 'ACCEPTED', 'REJECTED')),
    created_at      timestamptz NOT NULL,
    reviewed_at     timestamptz,
    -- Directory entry: created_at + 90 days. Announcement: the announcement's expires_at (M2-16).
    expires_at      timestamptz NOT NULL,
    purged_at       timestamptz,
    CONSTRAINT report_one_target CHECK (num_nonnulls(organization_id, cemetery_key, announcement_id) = 1),
    CONSTRAINT report_type_of_target CHECK (CASE WHEN announcement_id IS NULL
        THEN type IN ('WRONG_INFO', 'CLOSED', 'WRONG_CONTACT', 'OTHER')
        ELSE type IN ('WITHDRAWAL_REQUEST', 'NAME_WITHOUT_CONSENT', 'FALSE_ANNOUNCEMENT', 'WRONG_INFO') END),
    CONSTRAINT report_reviewed_when_decided CHECK ((status = 'PENDING') = (reviewed_at IS NULL)),
    CONSTRAINT report_expires_after_creation CHECK (expires_at > created_at),
    CONSTRAINT report_purged_without_comment CHECK (purged_at IS NULL OR comment IS NULL)
);

-- Foreign keys only: the moderation queue's indexes come with its queries (M2-28).
CREATE INDEX report_organization_id_idx ON report (organization_id);
CREATE INDEX report_cemetery_key_idx ON report (cemetery_key);
CREATE INDEX report_announcement_id_idx ON report (announcement_id);
```

Vérifié le 2026-10-29 sur `postgis/postgis:18-3.6` après V1 à V5 : chaque contrainte refuse sa ligne (aucune cible, deux cibles, type d'annonce sur une fiche et l'inverse, commentaire blanc ou de 501 caractères, `ACCEPTED` sans `reviewed_at`, `expires_at = created_at`, commentaire sur une ligne purgée, cimetière inconnu).

- `created_at` et `expires_at` sont écrits par l'API avec l'horloge injectée (pas de `DEFAULT now()`), pour que les tests maîtrisent l'échéance.
- `expires_at` et `purged_at` : la table peut contenir un nom (règle de rétention de `CLAUDE.md`). Une organisation ou un cimetière n'est jamais supprimé en pratique (`withdrawn_at`) ; `ON DELETE CASCADE` couvre une suppression manuelle.
- M2-16 ajoute `FOREIGN KEY (announcement_id) REFERENCES announcement (id) ON DELETE CASCADE`, et la règle d'échéance d'un signalement d'annonce.

## 3. `POST /api/v1/reports`

**Corps** (`application/json`, 4 Kio au plus, propriétés inconnues refusées) :

```json
{
  "cemeteryKey": "cimetiere-fictif-exemple",
  "type": "WRONG_CONTACT",
  "comment": "Le numéro du service ne répond plus"
}
```

| Champ | Règle |
| --- | --- |
| `organizationId` | UUID, facultatif |
| `cemeteryKey` | clé de cimetière, facultative |
| `announcementId` | UUID, facultatif |
| — | **exactement une** des trois cibles |
| `type` | fiche (organisation, cimetière) : `WRONG_INFO`, `CLOSED`, `WRONG_CONTACT`, `OTHER` ; annonce : `WITHDRAWAL_REQUEST`, `NAME_WITHOUT_CONSENT`, `FALSE_ANNOUNCEMENT`, `WRONG_INFO` |
| `comment` | facultatif ; nettoyé des espaces en début et en fin ; vide → `null` ; 500 caractères au plus (points de code, comme `char_length`) ; ni NUL ni surrogat isolé. Description OpenAPI : « Do not include personal data (names, phone numbers, e-mail addresses). » |

**201** : `{ "id": "0192…", "status": "PENDING", "createdAt": "2026-11-20T14:03:12Z" }`, comme dans StageKamp. Ni `Location`, ni écho du commentaire.

**Erreurs** :

| Cas | Statut | `type` | Paramètre de `errors` |
| --- | --- | --- | --- |
| Aucune cible, ou plusieurs | 400 | `/problems/invalid-parameter` | `target` : « exactly one of organizationId, cemeteryKey and announcementId is required » |
| Organisation inconnue ou retirée | 400 | idem | `organizationId` : « unknown organization » |
| Clé de cimetière mal formée ; inconnue ou retirée | 400 | idem | `cemeteryKey` : « invalid value » ; « unknown cemetery » |
| Annonce (jusqu'à M2-16, toujours) | 400 | idem | `announcementId` : « unknown announcement » |
| Type inconnu ; type qui ne va pas avec la cible | 400 | idem | `type` : « must be one of … » ; « not a report type for this target » |
| Commentaire trop long, NUL, surrogat isolé | 400 | idem | `comment` |
| Propriété inconnue (par exemple `email`) | 400 | idem | le nom de la propriété : « unknown property » |
| JSON mal formé, mauvais type JSON | 400 | idem | `body` ou le champ |
| Corps de plus de 4 096 octets | 413 | `/problems/content-too-large` | — |
| `Content-Type` autre que JSON | 415 | `/problems/unsupported-media-type` | — (lot de M2-13) |
| Trop de signalements | 429 | `/problems/too-many-requests` | en-tête `Retry-After` |

Toutes les erreurs de format et de référence sont renvoyées ensemble. **Aucune réponse ne recopie une valeur reçue**, commentaire compris (ADR 0003, point 1).

## 4. Limites de débit

`ReportRateLimiter` de StageKamp, sans changement de principe :
- **global** : 60 signalements par minute, comptés sur toute requête, même invalide ;
- **par cible** : 20 par heure et par fiche (clé `organization:<id>`, `cemetery:<key>`, plus tard `announcement:<id>`), comptés seulement pour une requête valide, avant l'écriture ;
- en mémoire, par instance ; aucune adresse IP, ni en base, ni dans les journaux.

Sans Cloudflare (décision du fondateur), la limite **par adresse IP** est celle du reverse proxy du VPS, en mémoire seulement (ADR 0005, point 1). M2-37 la configure pour `POST /api/v1/reports`. La description OpenAPI cite les deux niveaux. Risque résiduel, noté pour M2-21 : un flot de signalements de fiches peut épuiser la limite globale et retarder un signalement d'annonce ; M2-21 décidera s'il faut un seau global par sorte de cible.

## 5. Vie privée (reprise de `e1-signalements.md` de StageKamp et de l'ADR 0003)

- Anonyme : pas de compte (aucun jeton lu : la route n'est pas sous `/api/v1/me/`, `AccountBearerTokenResolver` l'ignore), pas d'adresse IP, pas d'agent utilisateur, pas d'identifiant d'appareil. Le test de la section 7 vérifie la liste exacte des colonnes.
- Seuls les champs de `ReportRequest` sont lus ; une propriété en plus est refusée, jamais stockée.
- Le commentaire n'est jamais journalisé, ni envoyé à Sentry, ni recopié dans une notification à l'équipe ou à une organisation (ADR 0003, pré-mortem 1). Aucun journal du corps des requêtes.
- **Rétention** (ADR 0003, point 7) : pour une fiche, `expires_at = created_at + 90 jours`. Le job horaire (M2-20) met alors `comment` à `NULL` et pose `purged_at`, puis supprime la ligne 12 mois après sa création. Les sauvegardes tournent sur 30 jours au plus.
- **Avant tout déploiement accessible depuis Internet** (M2-37), la purge de M2-20 doit être en place ; sinon la route reste fermée sur le serveur. C'est déjà l'ordre du calendrier (M2-20 au sprint 3, M2-37 au sprint 6).
- Le texte d'information près du champ (« anonyme, nous ne pouvons pas répondre, n'écrivez ni nom ni coordonnées, effacé au plus tard 3 mois après l'envoi ») vient avec l'écran de l'app (M3-08) et la politique de confidentialité (L-01), en FR, puis NL, AR et TR par des humains (ADR 0008).
- Un signalement ne modifie jamais une fiche : la correction passe par une pull request de contenu (ADR 0006) ou par le back-office, après vérification humaine (F3, M2-28).

## 6. Erreurs inattendues sans valeur (ADR 0003, point 1)

- URL JDBC : `logServerErrorDetail=false` (propriété du pilote PostgreSQL, vérifiée avec la version figée dans `docs/VERSIONS.md`). Une violation de contrainte ne contient alors plus `Failing row contains (…)`.
- `ApiExceptionHandler` : toute exception non gérée → 500, `type` `/problems/internal-error`, titre « Internal error », détail fixe « An unexpected error occurred ». Le journal ne garde que la classe de l'exception, le `SQLState` et le nom de la contrainte quand il y en a une ; jamais le message.
- La configuration PostgreSQL de production (`log_error_verbosity = terse`, `log_parameter_max_length_on_error = 0`) relève de M2-37.

## 7. Tests (tester vérifie)

**Backend** (`backend/src/test/kotlin/be/mazipro/janaza/report/`, Testcontainers ; commentaires sans donnée personnelle, comme « Le numéro du service ne répond plus ») :
- 201 pour une organisation et pour un cimetière ; ligne en base : cible, type, commentaire nettoyé, `PENDING`, `created_at` de l'horloge de test, `expires_at = created_at + 90 jours`.
- Commentaire `"   "` → `null` ; 500 caractères acceptés (dont des caractères de 4 octets) ; 501 refusés ; NUL et surrogat isolé refusés.
- Chaque erreur 400 de la section 3, et plusieurs erreurs indépendantes dans une seule réponse.
- Organisation retirée et cimetière retiré : « unknown ».
- `announcementId` : 400 « unknown announcement », avec `type: NAME_WITHOUT_CONSENT` comme avec `type: CLOSED` (le second ajoute l'erreur de type).
- 413 au-delà de 4 096 octets ; 415 avec `text/plain` ; 429 avec `Retry-After` après 60 requêtes en une minute, et après 20 signalements valides sur la même fiche en une heure (horloge fixe, `reset()` entre les tests comme dans StageKamp) ; une 21e sur une autre fiche passe.
- Un en-tête `Authorization` invalide n'empêche pas le signalement (route publique).
- **Colonnes** : `report` a exactement les colonnes de la section 2 (garde contre une colonne d'IP ou d'agent utilisateur ajoutée plus tard).
- **Journaux** : un commentaire qui contient le marqueur `Fictif-Commentaire-Secret` n'apparaît dans aucun journal capturé, ni dans la réponse, y compris quand l'insertion échoue sur une contrainte (insertion directe par le dépôt avec 501 caractères : l'exception ne contient pas « Failing row », le 500 a le détail fixe, le journal n'a que la classe, le `SQLState` et la contrainte).

**`OpenApiDocumentTests`** :
- `lists every api v1 endpoint` : ajouter `POST /api/v1/reports`.
- Nouveau test : l'opération documente 400, 413, 415 et 429 en `application/problem+json`, 429 avec `Retry-After` ; le schéma du corps a `additionalProperties: false` ; la description de `comment` contient « Do not include personal data » ; aucune exigence de sécurité.

**e2e** (`e2e/tests/api/reports.spec.ts`) :
- Données : une organisation `E2E …` et un cimetière `e2e-…` (nettoyés comme en M2-13 ; leurs signalements partent en cascade).
- 201 et ligne en base ; 400 sans cible, avec deux cibles, type de mauvaise cible, propriété `email` ; 413 avec un corps de 5 Kio ; 415 avec `text/plain`.
- Un commentaire qui contient `E2E-COMMENT-<runId>` : **devops** ajoute `E2E-COMMENT-` aux motifs que `e2e.yml` cherche dans les journaux du backend (étape « No token, UID, e-mail or deceased name in the backend logs »).
- Pas de test de 429 en e2e : il gênerait les autres tests ; il est couvert par le backend.

## 8. Hors périmètre

- Les signalements d'annonces en vrai : clé étrangère, échéance égale à celle de l'annonce, anonymisation immédiate sur `NAME_WITHOUT_CONSENT`, notification sans nom au publisher et à l'équipe (M2-16, M2-19, M2-21).
- La purge du commentaire et la suppression après 12 mois (job horaire, M2-20).
- La file de modération et le bouton « Effacer le commentaire » (M2-28).
- L'écran de signalement dans l'app (M3-08) et son texte d'information.
- La limite par adresse IP au reverse proxy (M2-37).

## Amendement du 2026-10-29 (décisions du fondateur, relecture privacy et revue tech-lead)

1. `NAME_WITHOUT_CONSENT` : `comment` interdit (400 sur `comment`), et contrainte `CHECK` dans une nouvelle migration (V7).
2. Le corps n'accepte plus `announcementId` mais `announcementShortId` (identifiant du lien court) ; jusqu'à M2-16, toute cible annonce reste refusée avec la même erreur qu'une annonce inconnue.
3. `ReportRequest.toString()` n'inclut jamais `comment`. `org.springframework.web`, `org.springframework.jdbc`, `org.postgresql`, `org.apache.coyote`, `org.apache.tomcat` et `org.hibernate` sont fixés à `INFO` ; un test vérifie qu'au niveau `TRACE` racine le commentaire n'apparaît dans aucun journal.
4. Le nom d'une propriété inconnue n'est renvoyé que s'il respecte `^[A-Za-z][A-Za-z0-9_]{0,31}$` ; sinon l'erreur porte sur `body`.
5. La limite globale compte toute requête sur `/api/v1/reports`, y compris un JSON illisible, un type inconnu, un 413 ou un 415 (filtre placé à côté de `RequestBodyLimitFilter`).
6. Un `type` inconnu ou absent ne masque plus les autres erreurs : il est lu comme du texte et validé avec les autres champs.
7. Après l'envoi, la réponse 201 est suivie, côté app et page, du contact de l'équipe (M3-08, M2-29).

## Mise en œuvre de l'amendement du 2026-10-29 (commit du 2026-10-30)

La section 3 ci-dessus est remplacée par l'amendement pour les points suivants, tels que livrés :
- le champ s'appelle `announcementShortId` (motif `^[0-9A-Za-z]{10}$`) ; `announcementId` est une propriété inconnue ;
- la cible manquante ou multiple répond « exactly one of organizationId, cemeteryKey and announcementShortId is required » ;
- `type` absent, inconnu ou d'un mauvais type JSON est signalé avec toutes les autres erreurs, dans un seul 400 ;
- `NAME_WITHOUT_CONSENT` avec un `comment`, même vide : « comment: must be absent for NAME_WITHOUT_CONSENT » ;
- une propriété inconnue qui n'est pas un identifiant simple répond `body: unknown property` ;
- la limite globale compte toute requête sur la route, y compris les 400, 405, 413 et 415.
