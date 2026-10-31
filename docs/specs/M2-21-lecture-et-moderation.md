# M2-21 — Lecture des annonces (flux public, page interne, journal privé) et modération

- **Tâche** : M2-21 (1 DJ au calendrier, **1,5 DJ estimée** : voir la section 11). Agents : `backend-dev`, `tester` (e2e). **Passage `privacy-officer` obligatoire** : portes de sortie du nom, commentaires de signalement.
- **Exigences** : C3, C4, C5, C6, E1, F3, N5, N9, N16, ADR 0003 (point 4 : « trois portes », composant unique ; point 5 : relecture a posteriori ; pré-mortem 4), ADR 0004 (point 11 : `no-store`), ADR 0005 (points 2 à 4).
- **Dépend de** : M2-17 (`AnnouncementViews`), M2-18 et M2-19 (transitions, routes internes, `internal_notification`).
- **Reprise de StageKamp** : pagination par curseur opaque et recherche par position (`CampSearchParams`, déjà repris en M2-13), `OpaqueCursor`.
- **Points de revue repris** :
  - S1 : la décision de l'équipe efface le commentaire d'un signalement d'annonce ;
  - S10 : aucune route publique ne renvoie l'identifiant court ;
  - S4 : fait en M2-19, section 10.3.
- **Revue privacy du 2026-10-31** (`docs/legal/sprint-3-specs-annonces.md`) appliquée :
  - **P1 (bloquant)** : aucune route sans compte ne renvoie l'UUID d'une annonce. Google le reçoit dans chaque push (ADR 0004, point 4), et le flux le relierait à une mosquée et à une date ;
  - P6 : portée d'un publisher par l'organisation qui publie.

## 1. Périmètre

| Route | Audience | Nom renvoyé ? |
| --- | --- | --- |
| `GET /api/v1/announcements` | public, sans compte | **jamais**, ni `shortId`, ni UUID d'annonce, ni heure de création ou de publication |
| `GET /api/v1/internal/announcements/{shortId}` | Astro seulement (jeton interne) | oui, jusqu'à `name_expires_at` |
| `GET /api/v1/publisher/announcements`, `GET /api/v1/publisher/announcements/{id}` | publishers de l'organisation | oui, jusqu'à `name_expires_at` |
| `GET /api/v1/admin/announcements`, `GET /api/v1/admin/announcements/{id}`, `POST …/{id}/review` | équipe | oui, jusqu'à `name_expires_at` |
| `GET /api/v1/admin/reports`, `POST …/{id}/decision`, `DELETE …/{id}/comment` | équipe | non (le commentaire, oui, pour l'équipe) |
| `GET` et `POST …/read` sur `/api/v1/admin/notifications` et `/api/v1/publisher/notifications` | équipe ; publishers | non |

Ce sont les portes de l'ADR 0003 (point 4) qui existent dans ce sprint : la page (lue par Astro), et les routes publisher et admin. Les routes d'un abonné (`/me/…`, limitées aux annonces diffusées) arrivent avec M2-32.

## 2. Composant unique des réponses (`AnnouncementViews`)

Créé en M2-17, complété ici. **C'est la seule classe qui construit une réponse portant une annonce.**

| Méthode | Retour | Filtre appliqué |
| --- | --- | --- |
| `publicItem(row, now)` | `PublicAnnouncementItem?` | `null` sauf si `status = PUBLISHED` et `now < expires_at` |
| `page(row, now)` | `Page.Published(view)`, `Page.Withdrawn` ou `Page.NotFound` | publiée et vivante → la vue ; `WITHDRAWN` et `now < expires_at` → retirée ; tout le reste → introuvable |
| `forPublisher(row, now)` | `PublisherAnnouncementView` | aucun filtre de statut (journal privé) |
| `forAdmin(row, now)` | `AdminAnnouncementView` | aucun filtre de statut |

- Partout : `deceasedName` seulement si `deceased_display` n'est pas nul **et** `now < name_expires_at` (ADR 0003, point 4). `now` est l'horloge injectée.
- **`PublicAnnouncementItem` n'a ni champ de nom, ni `shortId`, ni identifiant de publisher, ni UUID d'annonce, ni heure de création ou de publication** (P1) : c'est une autre classe, la règle tient à la compilation. L'UUID v7 contient l'heure de création à la milliseconde : une heure de création publique permettrait la même jointure que l'UUID.
- Les requêtes SQL des routes publiques filtrent aussi (`status = 'PUBLISHED' AND :now < expires_at`). Le composant revérifie : deux barrières.
- Couverture de 100 % (`announcement/rules`), avec les bornes `name_expires_at` et `expires_at` à la seconde.

## 3. `GET /api/v1/announcements` — flux public (C3, pré-mortem 4)

Route publique, sans compte. Un jeton éventuel est ignoré.

**Paramètres** (exactement **un** critère de lieu) :

| Paramètre | Valeurs | Effet |
| --- | --- | --- |
| `commune` | code REFNIS | mosquée de la prière située dans la commune |
| `lat`, `lon`, `radiusKm` | comme M2-13 (rayon de 0 exclu à 50, défaut 10) | mosquée dans le rayon, avec `distanceM` |
| `organizationId` | UUID | annonces dont la mosquée **ou** l'organisation qui publie est celle-ci |
| `limit`, `cursor` | 1 à 100, défaut 50 ; curseur chiffré (ci-dessous) | |

- Aucun critère, ou plusieurs → 400 `location` : « exactly one of commune, lat/lon and organizationId is required ». Commune ou organisation inconnue mais bien formée → liste vide (comme StageKamp).
- **Seulement les prières d'aujourd'hui ou plus tard** (date de Bruxelles), publiées et vivantes. Une prière passée reste lisible sur sa page jusqu'à J+7 (C5), mais le flux sert à se rendre à une prière : il ne liste pas le passé. C'est aussi un historique de moins à aspirer (pré-mortem 4).
- Ce filtre (`prayer_date >= aujourd'hui`) s'applique **sur chaque page, quel que soit le curseur** : un curseur pris la veille ne fait jamais lister le passé.
- Tri : `prayer_date`, puis l'ordre des prières (`FAJR`, `DHUHR`, `JUMUA`, `ASR`, `MAGHRIB`, `ISHA`), puis l'UUID interne, qui sert seulement à départager.
- **Curseur chiffré (P1)** :
  - il porte la sorte de recherche, `prayer_date`, le rang de la prière et l'UUID ;
  - il est chiffré en AES-GCM avec une clé de 256 bits tirée d'un `SecureRandom` au démarrage et gardée en mémoire seulement, puis encodé en base64url ;
  - personne ne peut le lire ni en fabriquer un. Il ne révèle ni l'UUID, ni l'heure de création ;
  - après un redémarrage, ou s'il vient d'une autre instance pendant un déploiement, il ne se déchiffre plus : 400 `cursor` « unknown or corrupted cursor », comme tout curseur invalide, et le client repart de la première page ;
  - un curseur d'une autre recherche → 400 « does not match the current search », comme M2-13 ;
  - les curseurs des routes publisher et admin restent ceux d'`OpaqueCursor`.

**Élément** (ADR 0003, point 4 : la formule selon `gender`, la mosquée, la date, la prière, l'heure estimée ; rien d'autre) :

```json
{
  "data": [
    {
      "gender": "MALE",
      "mosque": {
        "id": "0192f0c4-…",
        "name": "Mosquée Fictif Exemple",
        "address": "Rue Fictive 1, 1000 Bruxelles",
        "commune": { "nisCode": "21004", "nameFr": "Bruxelles", "nameNl": "Brussel" },
        "location": { "lat": 50.85, "lon": 4.35 }
      },
      "prayerDate": "2026-12-03",
      "prayer": "DHUHR",
      "estimatedTime": "13:30",
      "expiresAt": "2026-12-09T23:00:00Z",
      "distanceM": null
    }
  ],
  "pagination": { "nextCursor": null, "hasMore": false }
}
```

- **Aucun identifiant d'annonce** (décision par défaut du lead, 2026-10-31, que le fondateur peut changer). L'app n'en a pas besoin pour afficher la liste : elle la recharge entière. Si un besoin apparaît (M3), on ajoutera une clé publique tirée au hasard, sans lien avec l'UUID transmis par le push.
- `mosque.id` est l'identifiant de l'organisation, public dans l'annuaire : il ne désigne pas l'annonce.
- `Cache-Control: no-store` (ADR 0004, point 11) ; pas d'`ETag`.
- **Limite de débit** : celle du reverse proxy, par adresse IP, en mémoire (M2-37). Pas de seau global dans le backend : il permettrait à un seul client de bloquer le flux de tout le monde.
  - Écart avec la lettre du pré-mortem 4 (« `TokenBucket` de StageKamp »). Le flux sans nom ni identifiant court a peu de valeur pour un aspirateur, et la limite par IP du proxy le protège mieux qu'un seau partagé.
- Erreurs : 400 (paramètres, toutes ensemble), comme M2-13.

## 4. `GET /api/v1/internal/announcements/{shortId}` — la page `/{shortId}` (ADR 0005, points 2 et 3)

**Décision : route interne**, réservée à Astro par le jeton interne (spec M2-18-M2-19, section 7.1). Elle n'est pas joignable depuis Internet : le jeton est exigé, et le reverse proxy refuse `/api/v1/internal/` (M2-37). Raisons :
- c'est une des trois portes du nom (ADR 0003, point 4). Seule la page en a besoin en V1 : l'app reçoit ses annonces par l'accusé de réception (ADR 0004, point 5), pas par le lien court ;
- la page applique la version sans nom pour les robots (ADR 0005, R14). Une route JSON publique la contournerait sans effort ;
- une limite globale dans le backend permettrait à un seul client de bloquer toutes les pages. La limite par IP vit donc au reverse proxy, sur `/{shortId}` (M2-37), et la route interne n'en a pas.

**Réponses** :

| État (ADR 0005, point 3) | Statut | Corps |
| --- | --- | --- |
| `PUBLISHED` et `now < expires_at` | 200 | la vue ci-dessous |
| `WITHDRAWN` et `now < expires_at` | 410 | **nouveau** `/problems/gone`, titre « Gone », détail fixe « This announcement was withdrawn » |
| `DRAFT`, `EXPIRED`, après `expires_at`, identifiant inconnu ou mal formé | 404 | `/problems/not-found`, le même dans tous ces cas |
| en-tête interne absent ou faux | 404 | identique à une route inconnue |

**200** :

```json
{
  "deceasedName": "Fictif Exemple",
  "gender": "MALE",
  "mosque": {
    "id": "0192f0c4-…",
    "name": "Mosquée Fictif Exemple",
    "address": "Rue Fictive 1, 1000 Bruxelles",
    "location": { "lat": 50.85, "lon": 4.35 }
  },
  "prayerDate": "2026-12-03",
  "prayer": "DHUHR",
  "estimatedTime": "13:30",
  "burial": { "kind": "CEMETERY", "cemetery": { "key": "cimetiere-fictif-exemple", "name": "Cimetière Fictif d'exemple" }, "country": null },
  "ceremonyLanguage": "ar",
  "nameVisibleUntil": "2026-12-04T23:00:00Z",
  "expiresAt": "2026-12-09T23:00:00Z",
  "correctedAt": null
}
```

- `deceasedName` est `null` pour une annonce anonyme, après `name_expires_at`, ou après un masquage. Le bouton « Le nom a été publié sans l'accord de la famille » ne s'affiche que s'il est non nul (ADR 0005, point 3).
- La réponse ne contient ni `id`, ni identifiant de publisher, ni `shortId` (Astro le connaît déjà).
- `Cache-Control: no-store`. Astro ne calcule aucune échéance : il affiche ce que l'API renvoie.
- L'aperçu du mode essai (M2-17, section 6) a exactement cette forme.

## 5. Journal privé du publisher (C5)

**`GET /api/v1/publisher/announcements?organizationId=&status=&limit=&cursor=`**
- Les annonces des organisations dont le compte est publisher actif, choisies par `announcement.organization_id`, **jamais par `mosque_id`** (P6). Une mosquée ne voit pas, même sans nom, les annonces qu'une pompe funèbre a publiées pour une prière chez elle. `organizationId` facultatif : toutes ces organisations par défaut ; une autre organisation → liste vide.
- Tous les statuts, lignes purgées comprises, pendant 12 mois après la date de prière (le job supprime ensuite la ligne, M2-20).
- Tri : `prayer_date` décroissant, puis `id` décroissant ; curseur opaque.
- Élément : `PublisherAnnouncementView` (M2-17, section 5.4), nom jusqu'à `name_expires_at` seulement. Une ligne purgée garde la date, la prière, la mosquée, le type d'inhumation, le statut et les horodatages (R21). **Jamais `withdrawalUrl`.**

**`GET /api/v1/publisher/announcements/{id}`** : la même vue ; 404 pour une annonce inconnue ou d'une autre organisation.

## 6. Modération par l'équipe (E1, F3)

Routes admin (`is_admin` lu en base, M2-15). La correction, l'anonymisation et le retrait par l'équipe sont en M2-18.

**`GET /api/v1/admin/announcements?reviewed=&status=&shortId=&mosqueId=&prayerDate=&limit=&cursor=`**
- `reviewed=false` : la file de relecture a posteriori, c'est-à-dire les annonces `PUBLISHED`, vivantes, sans `reviewed_at`.
- Recherche par identifiant court, ou par mosquée et date. **Jamais par le nom** (ADR 0003, pré-mortem 2, exploitation).
- Tri : `created_at` décroissant, puis `id`.
- Élément : `AdminAnnouncementView` = la vue publisher, plus `publisherId` et `organization`.

**`GET /api/v1/admin/announcements/{id}`** : la vue ; 404 si inconnue.

**`POST /api/v1/admin/announcements/{id}/review`** :
- `reviewed_at = :now`. Audit `ANNOUNCEMENT_REVIEWED`.
- Seulement pour une annonce `PUBLISHED` non purgée, sinon 409 `/problems/conflict`.
- Déjà relue : 200 sans écriture.
- Une orthographe corrigée remet `reviewed_at` à `NULL` (M2-18) : l'annonce revient dans la file.

## 7. Signalements, côté équipe (F3, S1)

**`GET /api/v1/admin/reports?status=PENDING&target=ANNOUNCEMENT|DIRECTORY&limit=&cursor=`** : file par `created_at` croissant.

Élément :

```json
{
  "id": "0192f0c4-…",
  "type": "WITHDRAWAL_REQUEST",
  "status": "PENDING",
  "comment": "Le numéro du service ne répond plus",
  "target": {
    "kind": "ANNOUNCEMENT",
    "organizationId": null,
    "cemeteryKey": null,
    "announcement": { "id": "0192f0c4-…", "shortId": "AbCdEfGhIj", "mosque": { "id": "…", "name": "Mosquée Fictif Exemple" }, "prayerDate": "2026-12-03", "status": "PUBLISHED" }
  },
  "createdAt": "…",
  "reviewedAt": null,
  "expiresAt": "…",
  "purgedAt": null
}
```

- Jamais le nom du défunt dans cette liste : l'équipe ouvre l'annonce pour le voir.
- Le commentaire n'est lu que par l'équipe, jamais recopié ailleurs (notification, email, journal).

**`POST /api/v1/admin/reports/{id}/decision`**, corps `{ "status": "ACCEPTED" }` ou `REJECTED` :

```sql
UPDATE report
SET status = :status, reviewed_at = :now,
    comment   = CASE WHEN announcement_id IS NULL THEN comment ELSE NULL END,
    purged_at = CASE WHEN announcement_id IS NULL THEN purged_at ELSE :now END
WHERE id = :id AND status = 'PENDING';
```

- **S1** : le commentaire d'un signalement d'annonce est effacé à la décision. Celui d'une fiche reste 30 jours (job, M2-20, section 3.4).
- Audit `REPORT_DECIDED` (champs `{status, reviewed_at}`, plus `{comment, purged_at}` pour une annonce).
- 404 si inconnu. 409 si déjà décidé. 400 pour un statut autre que `ACCEPTED` ou `REJECTED`.
- Décider ne retire ni ne masque rien : l'équipe le fait par les routes de M2-18.

**`DELETE /api/v1/admin/reports/{id}/comment`** : le bouton « Effacer le commentaire » (M2-14, section 8 ; consignes de `docs/legal/m2-14-signalements.md`, section 6). `comment = NULL`, `purged_at = :now`, audit `REPORT_COMMENT_ERASED`. 204, idempotent.

## 8. Notifications internes (lecture)

- **`GET /api/v1/admin/notifications?unread=&limit=&cursor=`** : les lignes `TEAM`. **`GET /api/v1/publisher/notifications?unread=&limit=&cursor=`** : les lignes `ORGANIZATION` des organisations dont le compte est publisher actif. Tri `created_at` décroissant.
- Une notification d'organisation est écrite pour `announcement.organization_id`, jamais pour `mosque_id` (P6, et M2-19, section 8.3).
- Élément : `{ "id", "kind", "createdAt", "readAt", "announcement": { "id", "shortId", "mosque": { "id", "name" }, "prayerDate", "prayer", "status" } }`, plus `reportId` côté équipe. **Ni nom, ni commentaire.** Le portail et l'admin ouvrent l'annonce pour le reste.
- **`POST …/notifications/{id}/read`** : `read_at = :now` s'il est nul. 204. Une notification d'une autre audience ou d'une autre organisation → 404.

## 9. En-têtes

- `Cache-Control: no-store` sur toute réponse qui porte une annonce : flux public, route interne, routes publisher et admin, aperçu de l'essai. Les erreurs de ces routes comprises (M2-15, section 4.1).
- **`X-Robots-Tag: noindex`** sur toutes les réponses du backend (ADR 0005, point 4 : « L'API répond avec `X-Robots-Tag: noindex` sur toutes ses routes »). Pas encore en place : un `StaticHeadersWriter` dans la chaîne de sécurité, donc aussi sur les refus du pare-feu.

## 10. Tests (tester vérifie)

**Backend** (Testcontainers, horloge fixe ; noms `Fictif …`) :
- **Un test par route publique** (`C3 N5 public routes never return a name nor a short id`) :
  - avec en base une annonce nommée « Fictif Porte-Publique » et son identifiant court, appeler chaque route sans compte : flux par commune, par position et par organisation, plus `GET /api/v1/organizations`, `/cemeteries`, `/communes` et `/checklists` comme témoins ;
  - vérifier que le corps ne contient ni le nom, ni l'identifiant court, ni l'identifiant du publisher ;
  - **P1** : vérifier que ni le corps, ni le curseur décodé en base64url ne contiennent l'UUID de l'annonce, en texte ou en 16 octets, ni son heure de création ou de publication ;
  - vérifier que les clés de chaque élément du flux sont exactement celles de la section 3.
- **Contrat** (`OpenApiDocumentTests`) :
  - aucun schéma atteignable depuis une opération sans exigence de sécurité n'a de propriété `deceasedName`, `shortId`, `publisherId`, `createdAt` ou `publishedAt` ;
  - `PublicAnnouncementItem` a **exactement** les propriétés `gender`, `mosque`, `prayerDate`, `prayer`, `estimatedTime`, `expiresAt` et `distanceM`.
- Flux :
  - critère absent ou multiple → 400 ;
  - **curseur** : deux pages enchaînées ; un curseur modifié d'un octet → 400 ; un curseur pris avant un redémarrage (clé recréée dans le test) → 400 « unknown or corrupted cursor » ;
  - **curseur pris la veille** : l'horloge passe minuit à Bruxelles entre deux pages ; la page suivante ne contient aucune prière d'hier ;
  - prière d'hier exclue, d'aujourd'hui incluse (horloge à 23 h 30 UTC, déjà le lendemain à Bruxelles) ;
  - retirée et expirée exclues ;
  - tri et curseur sur deux pages ;
  - `distanceM` en recherche par position.
- Page interne :
  - 200 avec le nom à `name_expires_at` moins 1 seconde, `null` à `name_expires_at` même si le job n'est pas passé ;
  - 410 pour une annonce retirée avant `expires_at`, 404 après ;
  - 404 pour un brouillon, une annonce expirée, un identifiant inconnu ou mal formé, et sans en-tête interne. Ces 404 sont identiques hors `instance` ;
  - nom `null` après un signalement `NAME_WITHOUT_CONSENT`.
- Journal privé : ligne purgée visible sans nom ; annonce d'une autre organisation absente de la liste et 404 en détail ; jamais `withdrawalUrl`.
- Modération :
  - `reviewed=false` ne liste que les annonces non relues ;
  - `review` puis correction d'orthographe → l'annonce revient dans la file ;
  - recherche par identifiant court et par mosquée et date ;
  - aucun filtre par nom : un paramètre `name` est ignoré comme tout paramètre inconnu (même règle qu'en M2-13), et le résultat est celui de la requête sans lui.
- Signalements :
  - décision d'un signalement d'annonce → commentaire nul et `purged_at` posé dans la même requête ; fiche → commentaire gardé ;
  - seconde décision → 409 ;
  - effacement du commentaire → 204, puis 204 encore.
- Notifications : une organisation ne voit pas celles d'une autre (404 sur `read`) ; aucun champ de texte libre.
- **Portée (P6)** : une pompe funèbre publie pour la mosquée M ; le publisher de M ne voit cette annonce ni dans son journal privé (liste et détail : 404), ni dans ses notifications.
- En-têtes : `X-Robots-Tag: noindex` sur une route publique, une route admin, un 404, un refus du pare-feu ; `no-store` sur le flux et la page interne.
- **Journaux** : au niveau `TRACE` racine, le nom n'apparaît dans aucun journal d'une lecture de page, du flux ou d'une liste admin.

**e2e** (`e2e/tests/api/announcements-read.spec.ts`, `moderation.spec.ts`) :
- Le même contrôle « ni nom ni identifiant court » sur le flux public, contre la pile réelle.
- Page interne avec le jeton de `infra/.env` : 200, puis 410 après un retrait, puis 404.
- Relecture, décision sur un signalement (le commentaire `E2E-COMMENT-<run>` disparaît de la base).

## 11. Hors périmètre et charge

- Routes d'abonné (`/me/deliveries/…`) : M2-32. Pages Astro : M2-29. Écrans du portail et de l'admin : M2-26 et M2-28.
- **Obligations pour les tâches suivantes (P1)**, à reporter dans les milestones :
  - **M2-32** : l'accusé de réception (`POST /api/v1/me/deliveries/{announcementId}/receipt`) répond 404 si le compte n'a pas de ligne `delivery` pour cette annonce (ADR 0003, point 4). Sinon, un UUID connu, celui que voit Google, ouvrirait le nom.
  - **M2-29** : ni la page `/{shortId}`, ni le fichier `.ics` (champ `UID` compris), ni le texte de partage ne portent l'UUID de l'annonce. L'`UID` de l'`.ics` est tiré au hasard à chaque téléchargement : ni l'UUID, ni l'identifiant court, qu'un agenda synchronisé chez un tiers garderait.
- **Risque résiduel**, pour la DPIA : quelqu'un qui surveille le flux peut encore rapprocher une rafale de push de l'apparition d'une annonce (question C de la revue, pour l'avocat).
- Tableau de bord F4 et agrégats : M2-36.
- **Charge** : le flux public (0,25 DJ), la page interne (0,25), le journal privé (0,15), la modération et les signalements (0,4), les notifications (0,2) et les tests par route publique dépassent 1 DJ. Estimation : **1,5 DJ**.
