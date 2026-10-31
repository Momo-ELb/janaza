# M2-18 et M2-19 — Corrections, report, anonymisation, retraits, lien de retrait d'un proche, signalements d'annonce et notifications internes

- **Tâches** : M2-18 (1 DJ : corrections, report, anonymisation, retrait par le publisher ou l'équipe) et M2-19 (1 DJ : lien de retrait d'un proche, signalements d'annonce, notifications internes). Agents : `backend-dev`, `tester` (e2e), `devops` (une variable d'environnement). **Passage `privacy-officer` obligatoire** : nom, consentement, commentaire des signalements, lien secret.
- **Exigences** : C2, C5, C6, E1, E3, F3, N5, N9, N16, ADR 0003 (points 2, 4 à 7, amendement du 2026-10-29 sur les signalements), ADR 0004 (point 8 : la couture seulement), ADR 0005 (points 3 et 8).
- **Dépend de** : M2-16 et M2-17 (`announcement`, `AnnouncementTransitions`, `AnnouncementViews`).
- **Points de revue repris** :
  - S1 : purge du commentaire des signalements d'annonce avec le retrait, l'anonymisation ou la purge de l'annonce ;
  - S10 : identifiant court, même réponse pour tout identifiant inconnu ;
  - S4 : limites séparées par type de cible, contact de l'équipe sur un 429. Le point est rangé en M2-21 dans les milestones, mais il est traité ici, pour que le paquet `report/` ne soit modifié que par une tâche ;
  - M2-18 : `@JsonSetter(nulls = FAIL)` vérifié avant les premiers corps PATCH.
- **Revue privacy du 2026-10-31** (`docs/legal/sprint-3-specs-annonces.md`) appliquée :
  - P2 : corps du PATCH et du lien masqués, tests au niveau `TRACE` ;
  - P5 : filtre interne dans la chaîne de sécurité, même constante que la règle `permitAll` ;
  - P6 : portée par l'organisation qui publie ;
  - P9 : seau « annonce » réservé aux annonces vivantes ;
  - P12 : commentaire écrit après la fin du nom.

## 1. Périmètre

| Ce qui change | Route | Tâche |
| --- | --- | --- |
| Corrections et report de la date | `PATCH /api/v1/publisher/announcements/{id}` et `PATCH /api/v1/admin/announcements/{id}` | M2-18 |
| Passage à l'anonymat | `POST …/{id}/anonymisation` (publisher et admin) | M2-18 |
| Retrait par le publisher ou l'équipe | `POST …/{id}/withdrawal` (publisher et admin) | M2-18 |
| Nouveau lien de retrait | `POST /api/v1/publisher/announcements/{id}/withdrawal-link` | M2-19 |
| Retrait par un proche | `POST /api/v1/internal/withdrawals/preview` et `POST /api/v1/internal/withdrawals` (lus par Astro) | M2-19 |
| Signalements d'annonce acceptés, masquage immédiat sur `NAME_WITHOUT_CONSENT` | `POST /api/v1/reports` (existant) | M2-19 |
| Notifications internes au publisher et à l'équipe | table `internal_notification` | M2-19 |

Toutes les écritures passent par `AnnouncementTransitions` (`announcement/lifecycle`, couverture de 100 %).

## 2. Lecture des corps PATCH : présent, absent, `null`

- **Vérification demandée par la revue** : un test unitaire désérialise, avec l'`ObjectMapper` de l'application, une classe Kotlin dont un paramètre `x: String? = null` porte `@JsonSetter(nulls = Nulls.FAIL)`, avec le corps `{"x": null}`. Il attend une `InvalidNullException`, traduite en 400 sur `x` par `ApiExceptionHandler`.
  - Si le test échoue, backend-dev le note dans cette spec, et M2-31 (qui reprend `AccountUpdate` de StageKamp) n'utilisera pas ce procédé.
  - Le test reste dans tous les cas : il protège le procédé de StageKamp.
- **Le PATCH des annonces n'en dépend pas.**
  - Deux champs acceptent `null` avec un sens (« effacer ») : `estimatedTime` et `ceremonyLanguage`. Les autres le refusent.
  - Le corps est donc lu comme un `ObjectNode`, puis analysé par `AnnouncementPatch.parse` (dans `announcement/rules`).
  - Chaque champ y devient `Absent`, `Null` ou `Value(v)`. Toutes les erreurs sont groupées : propriété inconnue, mauvais type JSON, `null` refusé, valeur invalide. Le même procédé lit déjà `ReportRequest.type` (M2-14, D4).
  - La documentation OpenAPI vient d'une classe de description (`@Schema(implementation = AnnouncementPatchDocument::class)`), qui marque `estimatedTime` et `ceremonyLanguage` comme `nullable` et les autres comme non nullables.
- `{}` ne change rien et répond 200.
- **Masquage (P2)** : le `ObjectNode` ne sort jamais de `AnnouncementPatch.parse`. Aucune exception ne le cite, ni le texte JSON reçu. Le résultat de l'analyse a un `toString()` qui rend `<redacted>` pour `deceasedName`. Le corps lu par Spring n'est pas journalisé (niveaux verrouillés à `INFO`, M2-14).

## 3. Corrections et report (M2-18)

`PATCH /api/v1/publisher/announcements/{id}` (annonce d'une organisation dont le compte est publisher actif) et `PATCH /api/v1/admin/announcements/{id}` (équipe). Même service, l'acteur change : `PUBLISHER` ou `ACCOUNT`.

**Portée d'un publisher (P6)** : toutes les routes publisher de ce document (sections 3 à 6) choisissent l'annonce par `announcement.organization_id`, **jamais par `mosque_id`**. Une mosquée ne voit, ne corrige, ne rend anonyme ni ne retire l'annonce qu'une pompe funèbre a publiée pour une prière dans ses murs : elle reçoit 404.

```json
{ "prayerDate": "2026-12-04", "prayer": "ASR", "estimatedTime": null }
```

| Champ | `null` | Règle | Erreur 400 |
| --- | --- | --- | --- |
| `prayerDate` | refusé | **report** : strictement plus tard que la date actuelle ; seulement tant que le jour de la prière actuelle n'est pas fini à Bruxelles (`today ≤ prayer_date`) ; au plus la date de création à Bruxelles + 10 jours (ADR 0003, point 5). La même date ne change rien | `prayerDate` : « can only be postponed, before the end of the prayer day and within 10 days of the creation » |
| `prayer` | refusé | énumération ; `JUMUA` seulement si la date qui en résulte est un vendredi | `prayer` |
| `estimatedTime` | **efface** | `HH:MM` | `estimatedTime` |
| `mosqueId` | refusé | mosquée active | `mosqueId` : « unknown mosque » |
| `burial` | refusé | comme à la publication | `burial.*` |
| `ceremonyLanguage` | **efface** | ISO 639-1 | `ceremonyLanguage` |
| `gender` | refusé | `MALE` ou `FEMALE` (corrige la formule) | `gender` |
| `deceasedName` | refusé | **orthographe seulement** : l'annonce doit porter un nom visible (`deceased_display` non nul et `now < name_expires_at`) ; même normalisation et même format qu'à la publication | `deceasedName` : « a name cannot be added after publication » si l'annonce est anonyme ; « no name to correct any more » après `name_expires_at` ; format |
| `consentName`, `consentTextVersion`, `organizationId` | — | propriétés inconnues ici | « unknown property » |

**Effets** (une transaction, ligne verrouillée `FOR UPDATE`) :
- seules les colonnes dont la valeur change sont écrites, plus `corrected_at = :now` s'il y a au moins un changement ;
- **orthographe du nom** : `reviewed_at = NULL`, pour une nouvelle relecture a posteriori (ADR 0003, point 4) ;
- `audit_log` :
  - `ANNOUNCEMENT_POSTPONED` (champs `{prayer_date}`) pour un report ;
  - `ANNOUNCEMENT_CORRECTED` (noms des autres colonnes changées, `deceased_display` compris) pour le reste ;
  - deux lignes si le même PATCH fait les deux ;
- événements `AnnouncementEvent.Updated(id, kind)` : `POSTPONEMENT` (toujours poussé par M2-32), `CORRECTION` (la première est poussée) ou `NAME_SPELLING` (jamais poussé : la notification ne porte pas le nom). Un PATCH peut en publier plusieurs ;
- `name_expires_at` et `expires_at` suivent le report : ce sont des colonnes générées ;
- `report.expires_at` des signalements existants n'est pas recalculé : une échéance plus courte efface plus tôt, sans danger (S10).

**Réponse 200** : la vue publisher ou admin (`AnnouncementViews`).

| Cas | Statut | `type` |
| --- | --- | --- |
| Annonce inconnue, ou d'une organisation dont le compte n'est pas publisher actif | 404 | `/problems/not-found` |
| Annonce retirée, expirée, ou `now ≥ expires_at` | 409 | `/problems/conflict` (« the announcement is no longer published ») |
| Erreurs de champs | 400 | `/problems/invalid-parameter`, toutes ensemble, sans valeur recopiée |
| Violation d'une contrainte nommée (course à minuit) | 400 | sur le champ correspondant, comme en M2-17 |

**Écart avec l'ADR 0003, point 5** : le genre est corrigeable. L'ADR liste l'heure, la prière, les lieux et l'orthographe du nom. Mais un genre faux affiche la mauvaise formule (« une sœur » au lieu d'« un frère »), et le genre n'est pas un nom. Le retrait suivi d'une nouvelle annonce enverrait deux notifications pour rien.

## 4. Passage à l'anonymat (M2-18)

`POST /api/v1/publisher/announcements/{id}/anonymisation` et `POST /api/v1/admin/announcements/{id}/anonymisation`, sans corps.

- Annonce `PUBLISHED`, `now < expires_at`.
- Si elle porte un nom : `deceased_display = NULL`, `consent_name = false`. Le déclencheur empêche le nom de revenir (ADR 0003, point 4). `consent_text_version` reste, comme trace de ce qui avait été accepté.
- **S1** : dans la même transaction, purge des commentaires des signalements de l'annonce (section 9).
- Audit `ANNOUNCEMENT_ANONYMISED` (champs `{deceased_display, consent_name}`), avec l'acteur `PUBLISHER` ou `ACCOUNT`.
- Événement `Anonymised(id)` (signal silencieux aux téléphones en M2-32).
- Faite par l'équipe : notification `ANNOUNCEMENT_ANONYMISED` à l'organisation (section 8).
- Déjà anonyme : 200, rien n'est écrit (idempotent).
- **200** : la vue. 404 et 409 comme à la section 3.

## 5. Retrait par le publisher ou l'équipe (M2-18)

`POST /api/v1/publisher/announcements/{id}/withdrawal` et `POST /api/v1/admin/announcements/{id}/withdrawal`, sans corps.

Une transaction, `AnnouncementTransitions.withdraw(id, by, actor)` :

```sql
UPDATE announcement
SET status = 'WITHDRAWN', withdrawn_at = :now, withdrawn_by = :by,
    deceased_display = NULL, gender = NULL, withdrawal_token_hash = NULL, burial_cemetery_key = NULL,
    repatriation_country = NULL, ceremony_language = NULL, estimated_time = NULL, purged_at = :now
WHERE id = :id AND status = 'PUBLISHED' AND :now < expires_at;
```

- La purge est immédiate (ADR 0003, point 6). La base l'exige (`announcement_purged_when_ended`), vérifié le 2026-10-31 sur l'image.
- **S1** : purge des commentaires des signalements de l'annonce, dans la même transaction.
- Audit `ANNOUNCEMENT_WITHDRAWN` (champs : statut, horodatages et colonnes purgées).
- Événement `Withdrawn(id)`.
- Retrait par l'équipe : notification `ANNOUNCEMENT_WITHDRAWN` à l'organisation. Retrait par le publisher : aucune notification.
- **200** : la vue (sans nom, statut `WITHDRAWN`). Déjà retirée : 409. 404 comme à la section 3.
- Le publisher peut publier une nouvelle annonce s'il s'agissait d'une erreur (ADR 0005, point 3).

## 6. Nouveau lien de retrait (M2-19)

`POST /api/v1/publisher/announcements/{id}/withdrawal-link`, sans corps.

- Annonce `PUBLISHED`, `now < expires_at`. Sinon 409.
- Nouveau jeton (16 octets aléatoires, base64url, 22 caractères), stocké par son empreinte SHA-256. L'ancien ne vaut plus rien (ADR 0003, R7).
- Audit `WITHDRAWAL_LINK_REGENERATED` (champs `{withdrawal_token_hash}`).
- **200** : `{ "withdrawalUrl": "https://…/retrait/<jeton>" }`, `Cache-Control: no-store`. Jamais journalisé.

## 7. Retrait par un proche, par le lien secret (M2-19, C6)

### 7.1 Routes internes et jeton interne

Les pages publiques lisent l'API par le réseau interne de Compose (ADR 0005, point 2) : `/{shortId}` en M2-21, `/retrait/{jeton}` ici.

Ces routes sont sous `/api/v1/internal/**` :
- Spring Security les laisse passer sans jeton Firebase (M2-15, section 4.1) ;
- un filtre `InternalRouteFilter` exige l'en-tête `X-Janaza-Internal-Token` égal à `janaza.internal-token` (`JANAZA_INTERNAL_TOKEN`). La comparaison est en temps constant (`MessageDigest.isEqual` sur les octets) ;
- **P5** : le filtre est **dans la chaîne de sécurité, avant l'autorisation**. Il utilise la **même constante** `INTERNAL_PATHS` que la règle `permitAll` (M2-15, section 4.1). Aucun test de préfixe sur l'URI brute : ce que Spring Security laisse passer comme route interne est exactement ce que le filtre garde ;
- en-tête absent ou faux : **404 `/problems/not-found`**, identique à celui d'une route inconnue, sans `WWW-Authenticate`. Rien ne révèle que la route existe ;
- `JANAZA_INTERNAL_TOKEN` est **obligatoire**, 32 caractères au moins. Le backend ne démarre pas sans lui. devops :
  - `bootstrap.sh` le génère dans `infra/.env`, comme `POSTGRES_PASSWORD` ;
  - `.env.example` porte la clé ;
  - M2-29 le passe à Astro ;
  - M2-37 ajoute au reverse proxy un refus de `/api/v1/internal/` venant de l'extérieur, comme filet ;
- l'en-tête n'est jamais journalisé. Corps limités à 1 024 octets ;
- pas de limite de débit dans le backend : Astro est le seul client. La limite est celle du reverse proxy par adresse IP, en mémoire, sur les pages `/{shortId}` et `/retrait/…` (ADR 0005, point 1 ; M2-37). Une limite globale dans le backend permettrait à un seul client de bloquer toutes les pages ;
- OpenAPI : schéma de sécurité `internalToken` (clé d'API dans l'en-tête) sur ces opérations.
- **M2-37** (P5), à reporter dans les milestones :
  - le port du backend n'est pas publié sur l'hôte en production ;
  - le reverse proxy refuse `/api/v1/internal` et ses variantes depuis l'extérieur (barre finale, double barre, encodage, paramètre de chemin), ce qui se vérifie à la mise en service ;
  - une procédure décrit la rotation de `JANAZA_INTERNAL_TOKEN` (backend et Astro redémarrés ensemble, en journée).

Le jeton du lien de retrait va **dans le corps**, jamais dans l'URL de l'API : aucune trace d'URL (Sentry, journal d'un proxy) ne peut le garder. Le corps `{ "token" }` des deux routes a un `toString()` qui rend `<redacted>` (P2).

### 7.2 `POST /api/v1/internal/withdrawals/preview` — ce que montre la page, sans rien changer

**Corps** : `{ "token": "q0Z8…" }` (22 caractères base64url).

- Recherche : `withdrawal_token_hash = sha256(token)`, `status = 'PUBLISHED'`, `:now < expires_at`.
- **200** : `{ "mosque": { "name": "Mosquée Fictif Exemple", "address": "Rue Fictive 1, 1000 Bruxelles" }, "prayerDate": "2026-12-03", "prayer": "DHUHR", "estimatedTime": "13:30" }`. **Sans nom, sans genre, sans identifiant** (ADR 0005, point 3).
- Jeton mal formé, inconnu, ou annonce retirée, expirée, brouillon : **404** `/problems/not-found`, la même réponse dans tous les cas.
- Aucune écriture, aucune ligne d'audit. Astro appelle cette route sur le `GET` de la page : un aperçu de lien ou un scanner ne retire rien (ADR 0005, R7).

### 7.3 `POST /api/v1/internal/withdrawals` — retirer

**Corps** : `{ "token": "q0Z8…" }`. Astro appelle cette route sur le `POST` du bouton « Retirer l'annonce ».

- Même recherche, ligne verrouillée, puis `AnnouncementTransitions.withdraw(id, RELATIVE, RelativeLink)` (section 5), purge S1 comprise.
- Audit `ANNOUNCEMENT_WITHDRAWN`, acteur `RELATIVE_LINK` (sans identifiant).
- Notifications `ANNOUNCEMENT_WITHDRAWN` à l'équipe **et** à l'organisation (section 8), sans nom ni commentaire.
- **204**. Un second appel avec le même jeton répond 404 : le jeton est purgé avec l'annonce.
- 404 dans les mêmes cas que l'aperçu.

## 8. Notifications internes (M2-19)

### 8.1 Mécanisme retenu : une table d'identifiants

L'email Brevo n'arrive qu'en M2-33. Le mécanisme le plus simple qui marche dès maintenant, et sur lequel M2-28 (file de l'admin), M2-26 (portail) et M2-33 (emails) se branchent sans rien refaire : une **table `internal_notification`** qui ne contient **que des identifiants**.
- La mosquée et la date se lisent sur l'annonce, qui les garde après sa purge (journal privé). Aucune copie à purger.
- Ni nom, ni commentaire, ni texte libre : la règle de l'ADR 0003 (pré-mortem 1) tient par construction.
- M2-21 expose la lecture et le marquage « lu ». M2-33 ajoutera une colonne `emailed_at` et un passage d'envoi (patron « boîte d'envoi » : ligne écrite dans la transaction de l'action, envoi après).

**Alternatives écartées** :
- **calculer la file à la lecture** (annonces retirées par un proche, signalements en attente) : rien ne dirait à M2-33 ce qui est nouveau, et la file du publisher demanderait une requête différente par cas ;
- **envoyer tout de suite un email en dehors de Brevo** (SMTP du VPS) : un prestataire et un secret de plus, pour quelques semaines, et un email sortant à tester avant M2-33 ;
- **journaliser l'événement et laisser l'équipe lire les journaux** : contraire à N16, puisqu'un journal ne doit rien porter qui relie une famille à une annonce, et inutilisable par un publisher.

### 8.2 Migration `V11__create_internal_notification.sql`

```sql
-- Internal notifications to the team and to the publishers of an organization (C6, N9; ADR 0003, pre-mortem 1): a
-- withdrawal by a relative or by the team, a name masked by a report, an anonymisation by the team, a report on an
-- announcement. Identifiers only: the mosque and the date are read from the announcement, which keeps them after its
-- purge (private log). Never a name nor a report comment. Read in the portal and the admin (M2-21, M2-26, M2-28),
-- e-mailed later (M2-33). Deleted 90 days after their creation by the hourly job (M2-20), or with their announcement.
CREATE TABLE internal_notification (
    id              uuid PRIMARY KEY DEFAULT uuidv7(),
    audience        text NOT NULL CHECK (audience IN ('TEAM', 'ORGANIZATION')),
    organization_id uuid REFERENCES organization (id) ON DELETE CASCADE,
    kind            text NOT NULL CHECK (kind IN ('ANNOUNCEMENT_WITHDRAWN', 'ANNOUNCEMENT_ANONYMISED', 'NAME_MASKED',
                                                  'ANNOUNCEMENT_REPORTED')),
    announcement_id uuid NOT NULL REFERENCES announcement (id) ON DELETE CASCADE,
    report_id       uuid REFERENCES report (id) ON DELETE CASCADE,
    created_at      timestamptz NOT NULL,
    read_at         timestamptz,
    CONSTRAINT internal_notification_audience CHECK ((audience = 'ORGANIZATION') = (organization_id IS NOT NULL)),
    CONSTRAINT internal_notification_report CHECK ((kind IN ('NAME_MASKED', 'ANNOUNCEMENT_REPORTED')) = (report_id IS NOT NULL)),
    CONSTRAINT internal_notification_read_after_creation CHECK (read_at IS NULL OR read_at >= created_at)
);

CREATE INDEX internal_notification_inbox_idx ON internal_notification (audience, organization_id, created_at);
CREATE INDEX internal_notification_announcement_id_idx ON internal_notification (announcement_id);
CREATE INDEX internal_notification_report_id_idx ON internal_notification (report_id);
```

Vérifié le 2026-10-31 sur `postgis/postgis:18-3.6` :
- une notification d'équipe passe ;
- une notification d'équipe avec une organisation, ou un `NAME_MASKED` sans signalement, est refusé ;
- la suppression de l'annonce supprime ses notifications.

La table ne contient aucun nom : ni `expires_at` ni `purged_at`.

### 8.3 Quand une notification est écrite

| Événement | Équipe (`TEAM`) | Organisation de l'annonce (`ORGANIZATION`) |
| --- | --- | --- |
| Retrait par un proche (lien secret) | `ANNOUNCEMENT_WITHDRAWN` | `ANNOUNCEMENT_WITHDRAWN` |
| Retrait par l'équipe | — | `ANNOUNCEMENT_WITHDRAWN` |
| Anonymisation par l'équipe | — | `ANNOUNCEMENT_ANONYMISED` |
| Signalement `NAME_WITHOUT_CONSENT` qui masque un nom | `NAME_MASKED` (avec `report_id`) | `NAME_MASKED` (avec `report_id`) |
| Tout autre signalement d'annonce (dont `WITHDRAWAL_REQUEST`, N9) | `ANNOUNCEMENT_REPORTED` (avec `report_id`) | — |
| Actions du publisher lui-même, expiration, fin du nom | — | — |

Les lignes sont écrites dans la transaction de l'action, par un seul composant (`InternalNotifications.record`).

## 9. Purge des commentaires de signalement (S1)

Une seule fonction de `AnnouncementTransitions`, appelée dans la transaction de chaque retrait, anonymisation (par le publisher, l'équipe ou un signalement) et purge de l'annonce (job, M2-20) :

```sql
UPDATE report SET comment = NULL, purged_at = :now
WHERE announcement_id = :announcementId AND purged_at IS NULL;
```

La décision de l'équipe sur un signalement d'annonce efface aussi son commentaire (M2-21, section 7). Vérifié sur l'image le 2026-10-31 : après la purge, aucun commentaire ne contient le nom fictif de l'annonce.

**Limite (P12)** : un commentaire écrit **après** la fin du nom, le masquage ou l'anonymisation vit jusqu'à la décision de l'équipe ou l'expiration de l'annonce, 7 jours au plus. La phrase de l'ADR 0003 (amendement du 2026-10-29) est corrigée en ce sens. Consigne pour M2-28 : l'équipe décide les signalements d'annonce en premier.

## 10. Signalements d'annonce (M2-19, C6, S10, S4)

### 10.1 Cible

`POST /api/v1/reports` accepte enfin `announcementShortId` (motif `^[0-9A-Za-z]{10}$`, M2-14, amendement).

```sql
SELECT id, organization_id, expires_at,
       (deceased_display IS NOT NULL AND :now < name_expires_at) AS named
FROM announcement
WHERE short_id = :shortId AND status = 'PUBLISHED' AND :now < expires_at
FOR UPDATE;
```

- Pas de ligne : **400 `announcementShortId` : « unknown announcement »**, la même réponse pour un identifiant inconnu, expiré, retiré, en brouillon ou mal formé (S10). Une annonce d'essai n'existe pas (M2-17).
- Limite par cible : `announcement:<uuid>`, 20 par heure (`ReportRateLimiter.acquireForTarget`).
- `report.expires_at` = `expires_at` de l'annonce ; `created_at = :now`. Une violation de `report_expires_after_creation` (course à l'échéance) ou de `report_announcement_id_fkey` est traduite en « unknown announcement », jamais en 500 (S10).
- La réponse 201 reste `{ id, status, createdAt }`. Elle ne dit pas si un nom a été masqué.

### 10.2 `NAME_WITHOUT_CONSENT` : masquage immédiat (ADR 0003, point 4 ; R2)

Dans la transaction qui crée le signalement, si `named` est vrai :
1. insérer le signalement (sans commentaire : contrainte de V7) ;
2. `AnnouncementTransitions.anonymise(id, actor = PublicReport(reportId))` : nom à `NULL`, consentement à faux, purge S1 des autres commentaires, audit `ANNOUNCEMENT_ANONYMISED` avec l'acteur `PUBLIC_REPORT`, événement `Anonymised` ;
3. notifications `NAME_MASKED` à l'équipe et à l'organisation (section 8.3).

Sans nom visible (annonce anonyme, ou nom déjà effacé au lendemain de la prière), c'est un signalement ordinaire : `ANNOUNCEMENT_REPORTED` à l'équipe.

### 10.3 Limites globales par type de cible (S4)

- `ReportGlobalLimitFilter` tient **deux seaux** de 60 requêtes par minute :
  - « annonce » : le corps est un objet JSON dont `announcementShortId`, au premier niveau, **désigne une annonce publiée et vivante** (`SELECT 1 FROM announcement WHERE short_id = :shortId AND status = 'PUBLISHED' AND :now < expires_at`, par l'index unique) ;
  - « autre » : tout le reste, identifiants inconnus ou inventés compris (P9), corps illisible, trop grand ou d'un autre type.
- Un script qui envoie des identifiants au bon format mais inventés ne vide donc plus le seau des familles. Une attaque qui vise de vraies annonces suppose d'en avoir reçu les liens.
- Chaque requête compte une fois, même invalide (amendement M2-14, point 5). La limite par IP du reverse proxy (M2-37) reste la première barrière.
- Le filtre lit au plus 4 097 octets en mémoire pour classer la requête, puis rejoue ces octets à la suite de la chaîne. `RequestBodyLimitFilter` répond toujours 413 au-delà de 4 096.
- Un flot de signalements de fiches ne bloque donc plus la demande urgente d'une famille.
- Un 429 de `/api/v1/reports` porte l'extension `teamContact` : `{ "email": "<JANAZA_TEAM_CONTACT_EMAIL>" }`, plus `Retry-After` (S4).
  - Nouvelle propriété `janaza.team-contact-email`, obligatoire ;
  - `equipe@janaza.invalid` en local, en test et en e2e ;
  - l'adresse « vie privée » de l'équipe en production (M2-37).
- La page (M2-29) l'affiche avec le délai.
- La description OpenAPI de `POST /api/v1/reports` est mise à jour : signalements d'annonce acceptés, deux seaux, `teamContact`.

## 11. Tests (tester vérifie)

**Backend** (Testcontainers, horloge fixe ou `MutableClock` ; noms `Fictif …`, commentaires avec le marqueur `Fictif-Commentaire-Secret`) :
- `@JsonSetter(nulls = FAIL)` : le test de la section 2, quel que soit son résultat, et le résultat noté dans cette spec.
- **PATCH** : chaque ligne du tableau de la section 3 ; `{}` → 200 sans écriture ni audit ; `estimatedTime: null` efface ; `prayer: null` → 400 ; propriété `consentName` → 400 « unknown property » ; plusieurs erreurs ensemble.
- **Report** (C5) : de 1 et de 10 jours depuis la création acceptés ; 11 refusés ; vers plus tôt refusé ; le lendemain de la prière refusé (horloge à `prayer_date + 1` 00:00 à Bruxelles) ; la veille à 23 h 59 accepté ; `expires_at` et `name_expires_at` relus après le report ; `JUMUA` qui tombe un jeudi après le report → 400.
- **Orthographe** : `reviewed_at` remis à `NULL`, événement `NAME_SPELLING`. Sur une annonce anonyme → 400 « cannot be added » ; après `name_expires_at` (job non passé) → 400 ; la valeur n'est jamais dans la réponse d'erreur.
- **Anonymisation** : nom et consentement effacés ; commentaires des signalements de l'annonce effacés (`purged_at` posé), ceux d'une autre annonce intacts ; le nom ne peut pas revenir par PATCH ; notification à l'organisation seulement si l'équipe agit.
- **Retrait** (publisher, équipe, proche) : toutes les colonnes de `announcement_purged_row` nulles, `purged_at` posé, commentaires S1 effacés, `withdrawn_by` juste, notifications de la section 8.3 exactement.
- **Lien** :
  - l'aperçu ne change rien (ligne et audit identiques avant et après) et ne contient ni nom ni genre ;
  - le retrait répond 204, puis 404 au second appel ;
  - jeton inconnu, mal formé, d'une annonce retirée ou expirée (horloge après `expires_at`) → même 404, octet pour octet hors `instance` ;
  - après une régénération, l'ancien jeton → 404 et le nouveau marche.
- **Routes internes** : sans en-tête, avec un mauvais en-tête, avec un jeton Firebase valide mais sans en-tête → 404 identique à une route inconnue. Démarrage refusé sans `JANAZA_INTERNAL_TOKEN`, ou avec 31 caractères.
- **Variantes de chemin (P5)**, sans l'en-tête : `/api/v1/internal`, `/api/v1/internal/`, `/api/v1/internal/withdrawals/`, `/api/v1/internal/announcements/AbCdEfGhIj/` (M2-21), `/api/v1//internal/withdrawals`, `/api/v1/%69nternal/withdrawals` et `/api/v1/internal;x=1/withdrawals` ne répondent jamais 200 : 404, ou 400 du pare-feu. Avec l'en-tête, les variantes avec barre finale ne contournent rien non plus (même réponse que la route canonique, ou 404).
- **Portée (P6)** : une pompe funèbre publie pour la mosquée M ; le publisher de M reçoit 404 sur le PATCH, l'anonymisation, le retrait et la régénération du lien de cette annonce.
- **Signalements** :
  - `NAME_WITHOUT_CONSENT` sur une annonce nommée → nom effacé dans la même transaction, audit `PUBLIC_REPORT`, deux notifications `NAME_MASKED` ; sur une annonce anonyme → une notification `ANNOUNCEMENT_REPORTED` ;
  - identifiant court inconnu, retiré, expiré → même 400 ;
  - `expires_at` du signalement = celui de l'annonce ;
  - 61e signalement d'annonce en une minute → 429 avec `teamContact` et `Retry-After`, alors qu'un signalement de fiche passe encore, et inversement ;
  - **P9** : 100 signalements avec des identifiants courts bien formés mais inconnus comptent dans le seau « autre » ; un signalement sur une vraie annonce passe encore.
- **Notifications** : aucune colonne de texte libre (test de la liste exacte des colonnes, comme pour `report`) ; leur contenu ne contient jamais le marqueur ni le nom.
- **Journaux (P2)** : au niveau `TRACE` racine, ni le nom fictif, ni le commentaire, ni le jeton de retrait, ni l'en-tête interne n'apparaissent. Cas couverts :
  - un PATCH 200 et un PATCH 400, avec `deceasedName` ;
  - les deux routes internes, avec un jeton de retrait valide et avec un jeton inconnu ;
  - un 404 interne et un 409.

**`OpenApiDocumentTests`** : les nouvelles routes ; `internalToken` sur les routes internes ; `PATCH` documente `estimatedTime` et `ceremonyLanguage` comme nullables, les autres non ; 429 de `/api/v1/reports` avec `teamContact`.

**e2e** (`e2e/tests/api/announcements-changes.spec.ts`, `withdrawal-link.spec.ts`, ajouts à `reports.spec.ts`) :
- PATCH (report et correction), anonymisation, retrait par le publisher.
- Lien de retrait : aperçu (GET de la page simulé par l'appel interne), puis retrait ; `withdrawalUrl` lu dans la réponse de publication ; l'e2e lit `JANAZA_INTERNAL_TOKEN` dans `infra/.env`.
- Signalement `NAME_WITHOUT_CONSENT` par identifiant court : la page interne (M2-21) ne renvoie plus le nom.
- Les motifs de l'étape « No token… in the backend logs » d'`e2e.yml` couvrent déjà `Fictif` et `E2E-COMMENT-`. devops ajoute le motif d'un jeton de retrait de test, préfixé par la fixture (`e2eW`, 22 caractères), si l'e2e en fabrique.

## 12. Hors périmètre

- Diffusion des mises à jour, du retrait et de l'anonymisation aux téléphones (ADR 0004, point 8) : M2-32, branché sur les événements de la section 3 et des sections suivantes.
- Emails au publisher et à l'équipe : M2-33, sur `internal_notification`.
- Pages Astro `/retrait/{jeton}` et page d'annonce : M2-29.
- Décision de l'équipe sur un signalement, file de l'admin, lecture des notifications : M2-21.
- « Republier avec une autre date » dans le portail : M2-25.
