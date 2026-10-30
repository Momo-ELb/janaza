# M2-13 — Annuaire : `GET /api/v1/organizations`, `GET /api/v1/cemeteries`, communes, fraîcheur et problèmes par défaut

- **Tâche** : M2-13 (1,5 DJ). Agents : `backend-dev`, `tester` (e2e).
- **Exigences** : B1, B2, B3, B4, B5, A5, E2, N4, N10, N12, ADR 0003 et 0006 (amendements du 2026-10-29).
- **Dépend de** : M2-09 et M2-10 (tables). Les tests insèrent leurs données en SQL : M2-13 se développe en parallèle de M2-12 (import).
- **Point de revue repris** (revue `tech-lead` du sprint 1, M2-12 et M2-13) : les problèmes par défaut de Spring restants (paramètre requis absent, 405, 406, 415) prennent un `type` de l'API, comme le 404 (section 8). **Ce lot passe en premier** : M2-12 en dépend.

Conventions de StageKamp (`StageKamp/docs/specs/M1-07-api.md`) : base `/api/v1`, JSON en camelCase, types stricts, énumérations par leur nom, erreurs RFC 9457, pagination par curseur `{ data, pagination: { nextCursor, hasMore } }`. Routes publiques, sans authentification, en lecture seule (ADR 0006, point 7).

## 1. Ce qui est commun aux deux annuaires

- **`lang`** (obligatoire) : `FR`, `NL`, `AR` ou `TR`. Les textes de contenu (note, compétence, documents) suivent la règle S3 de M2-12 : `{ text, lang }`, `relu` seulement, sinon le FR. Les noms officiels, adresses, libellés de source et numéros ne sont pas traduits.
- **Fiches retirées** (`withdrawn_at` posé) : jamais renvoyées, ni en liste ni en détail.
- **Fraîcheur** (E2, N10) : chaque fiche a `verifiedAt` et `stale` (`today` à Bruxelles > `verified_at + 180 jours`, règle S5 de M2-12, même composant `content/rules`). Les places disponibles d'un cimetière ont leur propre `verifiedAt` et `stale`. Le rappel interne des 90 jours n'est **pas** dans l'API publique : il est dans le même composant, servira au tableau de bord admin (M2-36), et `validateContent` l'affiche déjà pour les fiches YAML (M2-11).
- **Recherche par position** (B5) : `lat` et `lon` (WGS 84) vont ensemble ; `radiusKm` (défaut 10, de 0 exclu à 50) exige `lat` et `lon`. Avec une position, les résultats sont triés par distance puis par identifiant, et portent `distanceM` ; sans position, par nom (collation de la base) puis par identifiant, et `distanceM` est `null`. Validation et messages repris de `CampSearchParams` de StageKamp (`lat and lon go together`, `requires lat and lon`, `must be greater than 0 and at most 50`, NaN refusé).
- **Pagination** : `limit` de 1 à 100 (défaut 50 : l'app synchronise tout l'annuaire pour le hors-ligne, N4, en peu de pages) ; `cursor` opaque (`OpaqueCursor` : sorte de tri, clé, identifiant). Un curseur d'une recherche par distance refusé dans une recherche par nom, et inversement (`does not match the current search`).
- **Cache** : `ETag` et `Cache-Control: no-cache`, 304 sur `If-None-Match` (section 4 de M2-12, même filtre).
- **Filtres de condition** : un filtre **n'exclut que ce qui est connu pour ne pas convenir**. Une valeur inconnue (`UNKNOWN`) ne cache jamais une fiche : une famille ne doit pas conclure qu'aucun cimetière n'accepte le linceul parce que personne ne l'a encore demandé. Chaque fiche renvoie sa valeur, et l'app affiche « à vérifier auprès du gestionnaire ».
- **Synchronisation hors ligne** (N4) : l'app parcourt toutes les pages sans filtre (ou avec `region=BRUSSELS`), garde le résultat et filtre en local ; l'`ETag` de la première page lui dit si quelque chose a changé. Les filtres serveur servent la première ouverture en ligne et les autres clients.

## 2. `GET /api/v1/organizations` (B2, B3, B4, A5)

**Paramètres** :

| Paramètre | Valeurs | Effet |
| --- | --- | --- |
| `lang` | `FR`, `NL`, `AR`, `TR` | obligatoire |
| `type` (répétable) | `MOSQUE`, `FUNERAL_HOME`, `COMMUNE`, `INTERCOMMUNALE`, `CONSULATE` | l'un de ces types |
| `region` | `BRUSSELS`, `FLANDERS`, `WALLONIA` | située dans la région, ou pompe funèbre qui la dessert (`service_regions`, B3 « zones couvertes ») |
| `commune` | code REFNIS à 5 chiffres | située dans la commune |
| `country` | code ISO 3166-1 alpha-2 (`MA`) | consulat de ce pays, ou pompe funèbre qui y rapatrie (A5, B3, B4) |
| `onCall` | `true` | joignable 24 h/24 (A5 « pompes funèbres de garde ») ; `false` est refusé (`must be true when present`) |
| `lat`, `lon`, `radiusKm` | voir section 1 | dans le rayon, tri par distance |
| `limit`, `cursor` | voir section 1 | |

Les filtres se combinent (ET) ; les valeurs d'un paramètre répété se combinent (OU). Une commune inconnue mais bien formée donne une liste vide, comme dans StageKamp.

**Élément** (`OrganizationView`, identique en liste et en détail) :

```json
{
  "id": "0192f0c4-7d1e-7c3a-9b2e-5a1f3c4d5e6f",
  "key": "consulat-fictif-exemple",
  "type": "CONSULATE",
  "name": "Consulat Fictif d'exemple",
  "nameNl": null,
  "address": "Rue de l'Exemple 2, 1000 Bruxelles",
  "commune": { "nisCode": "21004", "nameFr": "Bruxelles", "nameNl": "Brussel" },
  "region": "BRUSSELS",
  "location": { "lat": 50.842, "lon": 4.366 },
  "distanceM": 812.4,
  "languages": [],
  "phones": [
    {
      "number": "+3220000002",
      "label": "MAIN",
      "alwaysOpen": false,
      "hours": [ { "days": ["MO", "TU", "WE", "TH", "FR"], "opens": "09:00", "closes": "12:00" } ],
      "timeZone": "Europe/Brussels"
    },
    { "number": "+32400000003", "label": "EMERGENCY", "alwaysOpen": true, "hours": null, "timeZone": "Europe/Brussels" }
  ],
  "email": "consulat@example.org",
  "website": null,
  "onCall": true,
  "washingRoom": null,
  "services": [],
  "repatriationCountries": [],
  "serviceRegions": [],
  "country": "TR",
  "jurisdiction": { "text": { "text": "…", "lang": "FR" }, "sources": [ { "label": "…", "url": "https://…" } ], "verifiedAt": "2026-10-28", "stale": false, "toVerify": null },
  "documents": { "items": [ { "role": "BRING", "text": { "text": "…", "lang": "FR" } } ], "sources": [ … ], "verifiedAt": "2026-10-28", "stale": false, "toVerify": { "ask": { "kind": "CONSULATE", "organizationId": "0192f0c4-…", "cemeteryKey": null } } },
  "note": null,
  "sources": [ { "label": "…", "url": "https://…" } ],
  "verifiedAt": "2026-10-28",
  "stale": false
}
```

- `key` : la clé de contenu (`null` pour une mosquée ou une pompe funèbre). L'app relie ainsi les `calls[].organizationId` des checklists à sa copie locale.
- `hours: null` : horaires inconnus ; `timeZone` vaut `Europe/Brussels` quand le contenu n'en précise pas.
- `jurisdiction`, `documents`, `note` : fiches de contenu seulement (consulats, autorités), sinon `null`.
- `sources` : vide pour une fiche du back-office, vérifiée par l'équipe (`verifiedAt`). `verified_by` n'est jamais renvoyé.
- Pas d'avis ni de prix (B3).

**`GET /api/v1/organizations/{id}?lang=`** : la même fiche. `id` qui n'est pas un UUID → 400 `invalid-parameter` sur `id` ; inconnue ou retirée → 404 `not-found`.

## 3. `GET /api/v1/cemeteries` (B1, B5)

**Paramètres** :

| Paramètre | Valeurs | Effet |
| --- | --- | --- |
| `lang` | `FR`, `NL`, `AR`, `TR` | obligatoire |
| `status` (répétable) | `EXISTING`, `PLANNED` | défaut : `EXISTING` seul. Une parcelle prévue n'apparaît que sur demande |
| `plotType` (répétable) | `MUSLIM`, `MULTIFAITH` | l'un de ces types |
| `region` | `BRUSSELS`, `FLANDERS`, `WALLONIA` | région de la commune du cimetière |
| `commune` | code REFNIS | situé dans la commune |
| `residentOf` | code REFNIS | exclut seulement les cimetières `RESIDENTS_ONLY` dont la liste ne contient pas cette commune (« où mon père, habitant de Molenbeek, peut-il être inhumé ? ») |
| `shroudAllowed` | `true` | exclut seulement `shroud = NOT_ALLOWED` ; `false` est refusé |
| `lat`, `lon`, `radiusKm` | voir section 1 | un cimetière prévu sans position n'est jamais dans un rayon |
| `limit`, `cursor` | voir section 1 | |

**Élément** (`CemeteryView`, identique en liste et en détail) :

```json
{
  "key": "cimetiere-fictif-exemple",
  "name": "Cimetière Fictif d'exemple",
  "nameNl": "Begraafplaats Fictief voorbeeld",
  "status": "EXISTING",
  "plotType": "MULTIFAITH",
  "commune": { "nisCode": "21001", "nameFr": "Anderlecht", "nameNl": "Anderlecht" },
  "region": "BRUSSELS",
  "manager": { "id": "0192f0c4-…", "key": "commune-fictif-exemple", "type": "COMMUNE", "name": "Commune Fictif d'exemple", "nameNl": "Gemeente Fictief voorbeeld" },
  "address": "Avenue de l'Exemple 3, 1070 Anderlecht",
  "location": { "lat": 50.818, "lon": 4.284 },
  "distanceM": null,
  "conditions": {
    "residents": { "rule": "UNKNOWN", "communes": [ { "nisCode": "21001", "nameFr": "Anderlecht", "nameNl": "Anderlecht" } ] },
    "concession": { "rule": "UNKNOWN", "bodies": 3, "durationsYears": [30, 50] },
    "shroud": "UNKNOWN",
    "orientation": "UNKNOWN"
  },
  "places": null,
  "phones": [ { "number": "+3220000005", "label": "CEMETERY", "alwaysOpen": false, "hours": [ … ], "timeZone": "Europe/Brussels" } ],
  "email": null,
  "website": null,
  "note": { "text": "…", "lang": "FR" },
  "sources": [ { "label": "…", "url": "https://…" } ],
  "verifiedAt": "2026-10-28",
  "stale": false
}
```

- `places` : `{ "available": 120, "sources": [ … ], "verifiedAt": "…", "stale": false }`, ou `null` quand aucune source ne publie les places (ADR 0003).
- `shroud` (`ALLOWED`, `NOT_ALLOWED`, `UNKNOWN`) dit ce que fait le gestionnaire ; le droit bruxellois permet le linceul depuis le 18/01/2019 (arrêté du 20/12/2018), c'est une étape de checklist. `orientation` (`QIBLA`, `OTHER`, `UNKNOWN`) rapporte la déclaration du gestionnaire, sans avis (N12).
- `concession.bodies` est le nombre de corps de la concession proposée (Anderlecht : une concession « 3 corps », M0-01), pas un nombre de concessions.

**`GET /api/v1/cemeteries/{key}?lang=`** : la même fiche, y compris pour un cimetière `PLANNED`. Clé mal formée → 400 `invalid-parameter` sur `key` ; inconnue ou retirée → 404 `not-found`.

## 4. `GET /api/v1/communes` (B5, A5)

Reprise de `ReferenceController` de StageKamp : `GET /api/v1/communes?region=BRUSSELS` (filtre facultatif) renvoie `{ "data": [ { "nisCode": "21001", "nameFr": "Anderlecht", "nameNl": "Anderlecht", "region": "BRUSSELS" } ] }`, trié par `nameFr`. Liste de référence courte : **non paginée**, exception indiquée dans la description OpenAPI, comme dans StageKamp. Sert au choix de la commune (recherche B5, commune du décès pour l'appel A5). `ETag` et `no-cache` comme le reste. Région inconnue → 400.

## 5. Erreurs des trois routes

| Cas | Statut | `type` | Paramètre de `errors` |
| --- | --- | --- | --- |
| `lang` absent ; inconnu | 400 | `/problems/invalid-parameter` | `lang` : « is required » ; « must be one of FR, NL, AR, TR » |
| Énumération inconnue (`type`, `region`, `status`, `plotType`) | 400 | idem | le paramètre : « must be one of … » |
| `commune`, `residentOf` qui ne sont pas 5 chiffres ; `country` qui n'est pas `^[A-Z]{2}$` | 400 | idem | le paramètre |
| `onCall=false`, `shroudAllowed=false` | 400 | idem | « must be true when present » |
| Position incomplète ou hors bornes, rayon invalide | 400 | idem | `lat`, `lon`, `radiusKm` |
| `limit` hors de 1..100 ; curseur corrompu ou d'une autre recherche | 400 | idem | `limit`, `cursor` |
| `id` qui n'est pas un UUID ; `key` mal formée | 400 | idem | `id`, `key` |
| Fiche inconnue ou retirée (détail) | 404 | `/problems/not-found` | — |
| Autre méthode, `Accept` sans JSON | 405, 406 | section 8 | — |

Plusieurs paramètres invalides sont signalés ensemble quand ils sont indépendants, comme dans StageKamp.

## 6. Requêtes

- `JdbcClient` et SQL avec paramètres liés, comme `CampSearchRepository` de StageKamp ; la requête ne contient que les filtres actifs.
- Rayon : `ST_DWithin(location, ST_MakePoint(:lon, :lat)::geography, :radius)` et `ST_Distance` pour le tri.
- Organisations, `region` : `(o.region = :region OR :region = ANY (o.service_regions))`. `country` : `((o.type = 'CONSULATE' AND o.country = :country) OR :country = ANY (o.repatriation_countries))`.
- Cimetières, `residentOf` : `NOT (c.residents = 'RESIDENTS_ONLY' AND NOT (:nis = ANY (c.resident_communes)))`. `shroudAllowed` : `c.shroud <> 'NOT_ALLOWED'`. `region` : jointure sur `commune`.
- Toujours `withdrawn_at IS NULL`. Pas d'index GiST tant qu'une mesure ne le demande pas (quelques centaines de lignes).

## 7. Composant de fraîcheur

Dans `be.mazipro.janaza.content.rules` (couvert à 100 % par la règle Kover de M2-12) : `isStale(verifiedAt, today)` (plus de 180 jours) et `needsReverification(verifiedAt, today)` (plus de 90 jours), avec `today` = date de Bruxelles de l'horloge injectée. M2-12 le crée s'il passe en premier ; sinon M2-13 le crée et M2-12 le réutilise. Une seule définition des deux seuils dans tout le backend.

## 8. Lot « problèmes par défaut » (point de revue du sprint 1, à livrer en premier)

Dans `ApiExceptionHandler`, sur le modèle du 404 de route inconnue (commit `01571eb`) : chaque problème que Spring produit encore lui-même prend un `type` de l'API, un titre et un détail fixes, sans message interne de Spring. Le corps contient exactement `type`, `title`, `status`, `detail`, `instance` (le chemin), plus `errors` pour un 400.

| Situation | Exception de Spring | Statut | `type` | `title` | `detail` | En-têtes |
| --- | --- | --- | --- | --- | --- | --- |
| Paramètre de requête obligatoire absent | `MissingServletRequestParameterException` | 400 | `/problems/invalid-parameter` | Invalid parameter | `<nom>: is required` | — |
| Paramètre refusé par une annotation de validation | `HandlerMethodValidationException` | 400 | `/problems/invalid-parameter` | Invalid parameter | `<nom>: invalid value` | — |
| Méthode non acceptée par une route existante | `HttpRequestMethodNotSupportedException` | 405 | `/problems/method-not-allowed` | Method not allowed | « This URL does not accept this HTTP method » | `Allow`, gardé |
| `Accept` sans type compatible | `HttpMediaTypeNotAcceptableException` | 406 | `/problems/not-acceptable` | Not acceptable | « This resource is only available as application/json » | corps en `application/problem+json` quel que soit `Accept` |
| `Content-Type` refusé | `HttpMediaTypeNotSupportedException` | 415 | `/problems/unsupported-media-type` | Unsupported media type | « The request body must be application/json » | `Accept: application/json` |

- Le détail ne recopie ni la méthode, ni le type de contenu, ni les types acceptés envoyés par le client.
- Une route inconnue reste un 404, quelle que soit la méthode (`UnknownRoutesTests` inchangé).
- `HEAD` et `OPTIONS` sur une route existante gardent la réponse de Spring (200 et `Allow`).
- Le 500 des exceptions inattendues (ADR 0003, point 1) arrive avec M2-14, première table où entre un texte libre.

## 9. Tests (tester vérifie)

**Lot « problèmes par défaut »** (`DefaultProblemsTests`, MockMvc, paramétré sur les routes existantes au moment du test) :
- `GET` d'une route avec un paramètre obligatoire sans ce paramètre : 400, `type` `invalid-parameter`, `errors: [{ parameter, message: "is required" }]`.
- `POST`, `PUT`, `PATCH`, `DELETE` sur une route `GET` : 405, `type`, `Allow` contient `GET`, corps de cinq champs, aucun texte de Spring (« Request method »).
- `Accept: application/xml` et `Accept: text/html` sur une route JSON : 406, corps en `application/problem+json`.
- `POST /api/v1/reports` (dès M2-14) avec `Content-Type: text/plain` : 415, `Accept: application/json`. Avant M2-14, un contrôleur de test réservé aux tests suffit.
- Aucune réponse d'erreur sous `/api/v1` n'a `type: about:blank`.

**Organisations** (Testcontainers, lignes insérées en SQL, noms `Fictif …`) :
- Sans filtre : toutes les fiches actives, triées par nom ; une fiche retirée absente.
- `type` répété (OU), `region` (une pompe funèbre de Flandre qui dessert Bruxelles est incluse, une mosquée de Flandre non), `commune`, `country=MA` (consulat du Maroc et pompe funèbre qui rapatrie au Maroc ; pas le consulat de Turquie), `onCall=true`.
- Rayon : tri par distance, `distanceM` croissant, fiche à 10,1 km exclue d'un rayon de 10 km.
- Pagination : `limit=2` sur 5 fiches, trois pages, aucun doublon ni oubli, ex aequo de nom départagés par l'identifiant ; même chose par distance ; curseur de distance refusé sans position.
- Forme de l'élément : `key` nul pour une mosquée ; `phones` en camelCase avec `timeZone` par défaut ; `verifiedBy` absent ; `jurisdiction` d'un consulat avec repli FR quand la traduction est `a_relire`.
- Fraîcheur : vérifiée il y a 180 jours → `stale: false` ; 181 → `true`.
- Détail : 200, 400 sur un UUID invalide, 404 sur inconnu et sur retiré.

**Cimetières** :
- Par défaut seulement `EXISTING` ; `status=PLANNED` ; `status=EXISTING&status=PLANNED`.
- `residentOf` : un cimetière `RESIDENTS_ONLY` pour 21001 exclu pour 21012 et inclus pour 21001 ; un `UNKNOWN` et un `OPEN` toujours inclus.
- `shroudAllowed=true` : `NOT_ALLOWED` exclu, `UNKNOWN` et `ALLOWED` inclus.
- `plotType`, `commune`, `region`, rayon (un `PLANNED` sans position jamais dans un rayon) et pagination comme les organisations.
- Forme : `manager` résolu, communes de résidence nommées, `places` nul ou complet avec sa propre fraîcheur.
- Détail : 200 pour un `PLANNED`, 400 sur une clé `Bad_Key`, 404 sur inconnu et sur retiré.

**Communes** : 19 communes de `BRUSSELS` triées par nom ; `region=FLANDERS` → liste vide ; région inconnue → 400.

**Cache** : `ETag` et `no-cache` sur les cinq routes ; 304 sur `If-None-Match`.

**`OpenApiDocumentTests`** :
- `lists every api v1 endpoint` : ajouter `GET /api/v1/organizations`, `GET /api/v1/organizations/{id}`, `GET /api/v1/cemeteries`, `GET /api/v1/cemeteries/{key}`, `GET /api/v1/communes`.
- Les tests ajoutés par M2-12 (aucune écriture sur ces chemins ; 304 et `ETag` documentés) couvrent aussi ces routes.
- `lang` obligatoire avec ses quatre valeurs ; les paramètres répétables sont des tableaux ; la description de `GET /communes` dit qu'elle n'est pas paginée.

**e2e** :
- `e2e/tests/api/organizations.spec.ts` et `cemeteries.spec.ts`. Données : organisations nommées `E2E …`, clés de contenu et de cimetière `e2e-…`. Les organisations de test sont placées en Wallonie (`region=WALLONIA`, sans commune, autour de 49,68 / 5,81), où il n'y a pas de contenu réel : les tests de rayon et de tri n'y voient que leurs propres lignes. Les cimetières (commune bruxelloise obligatoire) sont vérifiés par leur présence ou leur absence et leur ordre relatif. Le nettoyage de `e2e/support/db.ts` supprime les cimetières `e2e-%`, puis les organisations `E2E %`.
- Parcours de toutes les pages avec `getAllPages` ; filtres principaux ; détail 404 ; 304.
- `e2e/tests/api/problems.spec.ts` : 400 « is required », 405 avec `Allow`, 406, et 415 dès M2-14.

## 10. Hors périmètre

- Écriture des fiches : mosquées et pompes funèbres par le back-office (M2-27, routes sous `/api/v1/admin/`), fiches de contenu par l'import (M2-12).
- Horaires de prière du jour d'une mosquée (B2) : non saisis en V1.
- Filtres par langue de prêche, salle de lavage ou service : l'app filtre en local sur sa copie complète.
- Tableau de bord des fiches à revérifier (F4, M2-36).
- Signalement d'une fiche (M2-14).
