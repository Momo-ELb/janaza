# Revue vie privée : code du sprint 3, annonces sans diffusion (M2-23)

- **Statut** : brouillon
- **Date** : 2026-11-02
- **Rédigé par** : rôle `privacy-officer`, pour le fondateur. Ce n'est pas un avis juridique : ce brouillon doit être relu par un avocat avant la bêta publique (N8).
- **Périmètre** : branche `sprint-3`, commit `1f72c27`, dont le code est celui de `49531f6` (le dernier commit ne touche que `CHANGELOG.md` et les milestones). Le diff du sprint est `git diff main..sprint-3`. On a lu :
  - `backend/src/main/kotlin/be/mazipro/janaza/` : `announcement/` (règles, cycle de vie, flux, vues), `retention/`, `report/`, `publisher/`, `account/`, `notification/`, `audit/`, `security/`, `api/`, `Deployment.kt`, `TestClock.kt` ;
  - les migrations `V9` à `V11`, `db/nonprod/afterMigrate.sql`, `application.yaml` ;
  - les tests correspondants sous `backend/src/test/`, l'étape des journaux de `.github/workflows/e2e.yml` et les fichiers `infra/compose*.yaml` et `.env.example`.
- **Références** :
  - section 5 de `docs/specs/M2-23-recette-annonces.md` ;
  - ADR 0003 (points 4 à 8 et amendements du 2026-10-29 et du 2026-10-31), ADR 0004 (point 4), ADR 0005, ADR 0007 ;
  - `docs/legal/sprint-3-specs-annonces.md` (P1 à P14), `docs/legal/m2-14-signalements.md` (S1 à S11), `docs/legal/revue-adr-0003-0007.md` (registre, section 8).
- **Méthode** :
  - On a suivi dans le code, et non dans les specs, chaque valeur sensible jusqu'à une réponse, un journal, une table annexe ou un tiers : le nom du défunt, le commentaire d'un signalement, le jeton de retrait, le code d'invitation, la personne de référence, l'UUID et l'heure de création d'une annonce, l'identifiant court.
  - Pour chaque échéance, on a vérifié le mécanisme (requête, contrainte, déclencheur) et le test aux bornes.
  - Le graphe `graphify` a servi à situer les fichiers. Aucun test n'a été lancé : la pile locale appartient au `tester`, et la lecture des tests a suffi pour chaque preuve citée.

## 1. Résumé

**Aucun constat bloquant.** Le code tient ce que promettent les specs et la revue du 2026-10-31.
- **Le nom** ne sort que par `AnnouncementViews`, et seulement avant `name_expires_at`, même si le job horaire est en retard. Les tests le vérifient à la seconde près.
- **Le consentement** est faux par défaut, versionné, et figé par la base après la publication. Un nom ne peut jamais revenir après un masquage.
- **Chaque échéance de l'ADR 0003 qui existe dans ce sprint** a son mécanisme et ses tests aux bornes, changements d'heure compris.
- **P1 est corrigé** : aucune route sans compte ne renvoie l'UUID d'une annonce ni son heure de création, et le curseur public est chiffré.
- **Les journaux** ne contiennent ni nom, ni commentaire, ni jeton, ni code, ni UID, ni identifiant court, au niveau `TRACE` racine compris, et aucun message d'exception n'est écrit.

**Un constat important** (M1) : le masquage immédiat du nom par une famille (R2) peut être bloqué la nuit par un script qui ne connaît qu'un seul lien d'annonce, celui qui circule sur WhatsApp. Il faut le corriger avant que `POST /api/v1/reports` soit ouvert sur Internet (M2-37). Je recommande de le faire dès M2-23 : environ 0,25 DJ.

**Quatre constats mineurs** (M2 à M5) : l'ordre du flux révèle l'ordre de création des annonces, la page publique donne l'heure exacte d'une correction, un chemin d'erreur échappe au gestionnaire 500, et le démarrage au niveau `TRACE` n'est pas testé.

**Verdict** : du point de vue de la vie privée, **M2-23 peut se fermer** quand les scénarios e2e et le canari sont verts (section 8 de la spec). Les six points soulevés par les développeurs sont acceptés, avec des obligations pour M2-29, M2-37 et M2-38 (section 4).

## 2. Ce qui est bien

- **Un seul constructeur de réponses.** Toutes les routes qui renvoient une annonce passent par `AnnouncementViews`. Cela vaut aussi pour les corrections, l'anonymisation et le retrait, qui reçoivent `AnnouncementViews::forPublisher` ou `::forAdmin` (`AnnouncementChangeControllers.kt:132-266`). `PublicAnnouncementItem` et `AnnouncementPageView` sont des classes à part, sans champ de nom côté flux, et sans UUID, identifiant court ni publisher.
- **La base protège le nom quoi que fasse le code** (`V10`) :
  - nom seulement avec la case cochée, et la case seulement avec une version ;
  - format du nom sans chiffre, chiffres d'autres écritures compris ;
  - après la publication, aucun nom ajouté, aucun consentement donné, version et date de publication figées ;
  - une ligne retirée ou expirée est toujours purgée ;
  - une ligne purgée ne contient plus aucun détail identifiant.
- **Le curseur public est chiffré** (`FeedCursors.kt`) : AES-GCM avec une clé de 256 bits en mémoire, un nonce par curseur, et des données associées qui lient le curseur à son usage. Le test du flux décode le curseur et vérifie qu'il ne contient ni l'UUID (en texte ou en 16 octets) ni l'heure (`AnnouncementFeedApiTests.kt:115-150`).
- **Les secrets** :
  - le code d'invitation et le jeton de retrait ne sont stockés que par leur empreinte SHA-256 ;
  - ils ne sont montrés qu'une fois, et tous les `toString()` qui les portent sont masqués ;
  - le jeton passe dans le corps, jamais dans une URL de l'API.
- **Le job** :
  - il travaille par lots avec `SKIP LOCKED`, sous un verrou consultatif ;
  - il reprend les lignes une par une en cas d'échec ;
  - son diagnostic ne contient que des types, le SQLSTATE, la contrainte et la table, jamais un message ;
  - le commentaire des signalements est purgé dans la même requête que le nom (`AnnouncementRepository.kt:370-420`).
- **Le serveur d'erreur de PostgreSQL ne sort jamais.** Le code ne lit que `serverErrorMessage.constraint` et `.table` (`SafeErrors.kt:37`, `RetentionPass.kt:67`, `ReportRepository.kt:71`), jamais `.detail` ni le `toString()` de `ServerErrorMessage`, qui contient la ligne refusée. `logServerErrorDetail=false` est posé dans l'URL, dans les propriétés de Hikari et dans `AdminCommand`.
- **Rien chez Google** : aucune revendication personnalisée (pas de SDK Admin de Firebase), et aucun code de diffusion dans ce sprint.

## 3. Constats

### M1 — Le masquage immédiat du nom peut être bloqué avec un seul lien d'annonce (important, avant M2-37, idéalement dans M2-23)

- **Où** :
  - `report/ReportGlobalLimitFilter.kt:39-44` : une requête est classée dans le seau « annonce » dès que son `announcementShortId` désigne une annonce vivante, **quel que soit le reste du corps**. Le test `AnnouncementReportApiTests.kt:207-221` en fait le comportement attendu : 60 requêtes invalides (`"type": "CLOSED"`) sur une annonce vivante vident le seau, et la demande de retrait suivante, sur **une autre** annonce, reçoit 429 ;
  - `report/ReportService.kt:59` : la limite de 20 signalements par heure et par annonce s'applique aussi à `NAME_WITHOUT_CONSENT`, avant le masquage.
- **Risque** :
  - L'identifiant court circule dans tous les partages WhatsApp. Avec un seul lien, un script peut :
    - envoyer 60 requêtes invalides par minute : le seau « annonce » reste vide pour **toutes** les familles ;
    - ou envoyer un signalement valide toutes les 3 minutes sur une annonce nommée : la famille qui demande le masquage reçoit 429, avec l'adresse de l'équipe, que personne ne lit la nuit.
  - La promesse R2 (« un signalement `NAME_WITHOUT_CONSENT` rend l'annonce anonyme immédiatement ») tombe. Le scénario est réaliste : un désaccord entre proches sur l'affichage du nom.
  - P9 a fermé le cas des identifiants inventés, pas celui d'un vrai lien.
- **Changement demandé** :
  1. **Un troisième seau, `MASKING`**, réservé à `NAME_WITHOUT_CONSENT` sur une annonce dont le nom est encore affiché. `ReportBuckets` lit aussi `type`, et interroge `deceased_display IS NOT NULL AND :now < name_expires_at` par l'index unique.
     - **Ce seau ne peut pas être détourné** : chaque requête qui y entre efface un nom, c'est-à-dire qu'elle ramène l'annonce à son état par défaut. Une fois l'annonce anonyme, les requêtes suivantes retombent dans les autres seaux.
  2. **`ReportService`** n'appelle pas `acquireForTarget` pour un `NAME_WITHOUT_CONSENT` dont la cible est `named`. Le verrou `FOR UPDATE` de `lockReportable` sérialise les requêtes : seule la première masque, les autres trouvent `named = false` et comptent normalement.
  3. **Seau « annonce »** : un même identifiant court n'y compte que 20 fois par heure, la limite par cible. Au-delà, la requête va dans `OTHER`. Un seul lien ne vide donc plus le seau des demandes de retrait des autres familles.
  4. **Tests** (`AnnouncementReportApiTests`) :
     - `C6 R2 S4 sixty invalid requests on one live short id never block the masking of another named announcement` ;
     - `C6 R2 S4 twenty reports in an hour on a named announcement never block its NAME_WITHOUT_CONSENT` ;
     - `S4 once the name is masked, NAME_WITHOUT_CONSENT counts like any other report` ;
     - `P9 one short id counts at most 20 times an hour in the announcement bucket`.
  5. Le test `S4 the 61st announcement report in a minute…` est réécrit avec plusieurs identifiants.

### M2 — L'ordre du flux public révèle l'ordre de création des annonces (mineur, M2-21, avant M2-32)

- **Où** : `announcement/feed/AnnouncementFeedRepository.kt:67` et `:79` (`ORDER BY a.prayer_date, <rang de la prière>, a.id`) ; `AnnouncementFeedParams.kt:59`.
- **Risque** :
  - L'UUID v7 commence par l'heure de création. Entre deux annonces de même date et de même prière, le flux les range donc dans leur ordre de création. C'est le cas fréquent du vendredi : plusieurs janazas après le Jumua, dans des mosquées différentes.
  - À partir de M2-32, Google connaît les UUID poussés à chaque appareil, donc leur ordre. Une seule capture du flux l'aide à associer chaque push à une mosquée, sans surveillance active.
  - C'est une version passive de la jointure que P1 a fermée.
- **Changement demandé** :
  - départager sur `a.short_id`, tiré au hasard et unique, au lieu de `a.id`, dans le tri et dans la clé du curseur chiffré ;
  - test `P1 two announcements of the same date and prayer are listed in the order of their short ids, not of their creation`.

### M3 — La page publique donne l'heure exacte d'une correction (mineur, M2-21, avant M2-29)

- **Où** : `announcement/view/AnnouncementResponses.kt:259-260` (`AnnouncementPageView.correctedAt`), rempli par `AnnouncementViews.kt:174`.
- **Risque** :
  - Une correction déclenche un push « mise à jour » à partir de M2-32 (ADR 0004, point 8). L'instant de la correction, à la microseconde, est donc l'instant d'un push que Google voit avec l'UUID.
  - Quiconque a le lien relie alors cet UUID à la mosquée. Google peut avoir ce lien : un aperçu de lien dans un service de Google, Chrome.
  - Le risque est faible, mais c'est l'esprit de P1 (« ni heure de création ou de publication »), et la page n'a pas besoin de cette précision.
- **Changement demandé** :
  - remplacer `correctedAt` par un booléen `corrected` dans `AnnouncementPageView`, et garder l'instant pour les vues publisher et admin. La page affiche « Informations mises à jour » (question 2) ;
  - à défaut, tronquer à l'heure ;
  - le test du contrat OpenAPI de la page suit.

### M4 — Une erreur dans le filtre des signalements échappe au gestionnaire 500 (mineur, M2-19)

- **Où** : `report/ReportGlobalLimitFilter.kt:97-104`. `ReportBuckets.classify` interroge la base dans un filtre de servlet, hors de `DispatcherServlet`.
- **Risque** :
  - Si la base est indisponible, l'exception remonte à Tomcat. `StandardWrapperValve` l'écrit en `ERROR` avec son message et sa pile, malgré le plafond `INFO` sur `org.apache.catalina`, puis la page `/error` de Spring Boot répond, sans `application/problem+json`.
  - Aujourd'hui, ce message ne contient aucune valeur : l'identifiant court est un paramètre lié, et `logServerErrorDetail=false`. Mais la règle « 500 sans détail, journal sans message » n'est plus garantie sur ce chemin.
- **Changement demandé** :
  - entourer `classify` d'un `try`/`catch (RuntimeException)` qui classe la requête dans `OTHER`. La requête continue, et le service rencontre la même panne, qui passe alors par `ApiExceptionHandler` ;
  - test au niveau `TRACE` racine avec un dépôt qui échoue : aucun message, un 500 au format problème.

### M5 — Le démarrage au niveau `TRACE` racine n'est pas testé (mineur, M2-23)

- **Où** : tous les tests de journaux passent la racine à `TRACE` après le démarrage (par exemple `AnnouncementReadLogsTests.kt:72`). Or `application.yaml` (ligne 87) prévoit `LOGGING_LEVEL_ROOT=TRACE` « une nuit d'incident », c'est-à-dire **au démarrage**.
- **Risque** : au démarrage, d'autres journaux tournent (liaison des propriétés, création des beans, configuration de Hikari et de Flyway, rapport des conditions). Aucun test ne vérifie qu'ils n'écrivent ni `JANAZA_INTERNAL_TOKEN`, ni `POSTGRES_PASSWORD`. Je n'ai trouvé aucun chemin qui le fasse, mais rien ne le garantit pour la suite.
- **Changement demandé** : un test qui démarre le contexte avec `logging.level.root=TRACE`, un jeton interne marqué et un mot de passe marqué, puis vérifie qu'aucun des deux n'apparaît dans la sortie. Le rappel `afterMigrate` de Flyway s'exécutant au démarrage, le test couvre aussi la garde hors production.

## 4. Points soulevés par les développeurs

| Point | Avis | Conditions |
| --- | --- | --- |
| **Identifiant court dans l'URL** de la page interne et de la recherche admin `?shortId=` | **Accepté.** L'identifiant court est par nature un lien porteur : il est dans l'URL de la page publique. Le backend ne l'écrit dans aucun journal, au niveau `TRACE` racine compris (`AnnouncementReadLogsTests.kt:60-95`) | M2-37 : aucun journal d'accès au proxy pour les hôtes de Janaza (ADR 0005), et Astro n'écrit pas les URL qu'il appelle. **M2-38, nouvelle obligation** : le SDK Sentry du portail enregistre par défaut l'URL de chaque appel `fetch` dans ses fils d'Ariane. `beforeBreadcrumb` retire la chaîne de requête et tout segment de chemin qui suit `/announcements/` |
| **`ReportBuckets` : une requête par identifiant bien formé**, dont le temps de réponse dirait si l'identifiant est vivant | **Accepté, sans changement.** Il existe 62^10 ≈ 8,4 × 10^17 identifiants : une énumération est impossible. La réponse 400 dit déjà si un identifiant est vivant (le corps contient « unknown announcement » ou non), et elle le doit, puisqu'une famille doit savoir que sa demande est partie. L'oracle ne sert qu'à quelqu'un qui a déjà le lien, et il n'apprend rien que la page ne lui dise | Le seau `MASKING` de M1 ajoute une requête du même genre : même avis |
| **Tout publisher actif de l'organisation peut régénérer le lien de retrait** | **Accepté.** Ce publisher peut déjà retirer, anonymiser et corriger l'annonce, ce qui est plus fort. La régénération est auditée avec l'identifiant du publisher (P6 vérifié) | M2-26 : le portail confirme avant (« l'ancien lien donné à la famille ne marchera plus »). M2-29 : la page `/retrait/…` d'un jeton inconnu affiche le contact de l'équipe et le chemin « Signaler », pour qu'une famille dont le lien a été remplacé ne reste pas bloquée |
| **Chaque 429 porte l'adresse de l'équipe** | **Accepté**, à condition que ce soit une adresse de rôle (équipe ou vie privée), jamais la boîte d'une personne. L'adresse est déjà publique dans la politique de confidentialité | M2-37 : la valeur de production est l'adresse vie privée |
| **Commentaire écrit après le masquage, gardé jusqu'à la décision ou l'expiration** (P12) | **Accepté.** L'ADR est corrigé. La file met les signalements d'annonce en premier (`ReportModerationRepository.kt:57`), la décision efface le commentaire (`:100-104`), et le bouton « Effacer le commentaire » existe (`ReportModerationService.eraseComment`) | Risque résiduel décrit dans la DPIA : 7 jours au plus après la prière |
| **Le job écrit les UUID des lignes sautées** (P11) | **Accepté.** Ce sont des identifiants pseudonymes, utiles à l'exploitation (`RetentionBatches.kt:102`). L'UUID d'une annonce est celui que Google reçoit dans un push, mais ces journaux restent sur le VPS | M2-37 fixe la durée des journaux (7 jours proposés, ligne T8). M2-38 : si l'appender Logback de Sentry est activé, ces lignes partent chez Sentry, ce qu'il faut inscrire au registre (T8). Elles ne vont jamais chez Google |

## 5. Verdict par point de la section 5 de la spec

### 5.1 Nom : conforme

- **Aucune route publique ne renvoie le nom.** `PublicAnnouncementItem` n'a pas de champ de nom. Le test parcourt les trois critères du flux et les autres routes publiques, et vérifie la liste exacte des clés (`AnnouncementFeedApiTests.kt:115-150`).
- **Le nom ne sort que par la page interne, les routes publisher et admin**, toutes construites par `AnnouncementViews.visibleName` (`AnnouncementViews.kt:50-54`) :
  - `pageView`, `forPublisher`, `forAdmin` (qui reprend `forPublisher`), `published` ;
  - et `testPreview`, dont le nom est fictif et n'est jamais stocké.
- **Aucune autre lecture de `deceased_display`** dans le code principal en dehors du dépôt, du job et de ces vues (vérifié par recherche).
- **Les résumés** des signalements et des notifications (`AnnouncementViews.summary`) n'ont pas de nom.
- **Tests aux bornes** : à la seconde près, avant le passage du job (`AnnouncementViewsTest`, `InternalAnnouncementPageApiTests.kt:143`) ; masquage immédiat sur la page (`:216`).

### 5.2 Consentement : conforme

| Exigence | Preuve |
| --- | --- |
| Case décochée par défaut | `consentName` vaut faux sauf s'il est envoyé à `true` (`AnnouncementValidation.kt:244-250`). Colonne `DEFAULT false` (`V10`) |
| Version enregistrée | Seule `ConsentText.CURRENT_VERSION` est acceptée (`:293-305`). `announcement_consent_has_version`. Figée après la publication (déclencheur, P7) |
| Nom refusé sans la case | 400 « requires consentName », jamais d'effacement silencieux (`:313-330`), et `announcement_name_needs_consent` en base |
| Aucun ajout de nom après la publication | Déclencheur `announcement_update_rules` (`V10:140-146`). La correction refuse aussi un nom sur une annonce anonyme ou après la fin du nom (`AnnouncementCorrections.kt:149-168`) |
| Masquage définitif | `deceased_display = NULL, consent_name = false` (`AnnouncementRepository.kt:205-209`), et le déclencheur empêche le retour |
| Preuve du consentement (R18) | L'audit nomme `deceased_display`, `consent_name` et `consent_text_version`, sans valeur, avec le publisher et l'heure (`AnnouncementTransitions.written`) |

Rappel P13 : `"2026-10-28"` reste une version provisoire. Le texte est validé en L-01, avec une nouvelle version avant la première annonce réelle.

### 5.3 Rétention : conforme pour ce sprint, avec une ligne sans mécanisme couverte par P13

| Ligne (ADR 0003, point 7) | Mécanisme dans le code | Tests aux bornes |
| --- | --- | --- |
| **Nom consenti** | Lecture filtrée sur `name_expires_at` ; étape 1 du job (`NameEndStep`), avec la purge des commentaires dans la même requête ; masquage, anonymisation et retrait dans la transaction de la requête | `AnnouncementStepsTests.kt:46-81`, à −1 s et à l'échéance, nuits de changement d'heure ; vues à la seconde ; masquage par signalement |
| **Genre, jeton, inhumation détaillée, pays, langue, heure** | Étape 2 (`ExpiryStep`) depuis `PUBLISHED` et `DRAFT` ; retrait ; contrainte `announcement_purged_row` | `AnnouncementStepsTests.kt:83-118` (−1 s et échéance, changement d'heure, idempotence) ; retard d'une heure rattrapé |
| **Annonce sans nom (journal privé)** | Étape 3, 12 mois après la date de prière, à Bruxelles ; seule une ligne purgée est supprimée | `:147` et `:180`. **À corriger** (note du lead du 2026-11-02) : le test ne vérifie pas vraiment la cascade des signalements, que l'étape 4b a déjà supprimés |
| **Commentaire de signalement** | Effacé à la décision (annonce), au retrait, à l'anonymisation, à la fin du nom et à l'expiration ; fiche : 90 jours, ou 30 jours après la décision ; ligne supprimée après 12 mois, ou avec l'annonce | `TableStepsTests.kt:52`, `:84` (« not the day before »), `:98` |
| **Personne de référence** | Révocation (même transaction) ; étape 5 : fin de la vérification, compte supprimé, invitation inutilisée depuis 30 jours ; étape 5b : ligne pseudonyme supprimée 12 mois après la purge | `TableStepsTests.kt:118` (29 et 30 jours) ; `:161` (veille et jour des 12 mois) |
| **Journal d'audit** | Étape 6, 12 mois, bornée par les deux horloges | `TableStepsTests.kt:189` |
| **Notifications internes** (nouvelle ligne de l'amendement du 2026-10-31) | Étape 7, 90 jours ; cascade avec l'annonce, le signalement ou l'organisation | `TableStepsTests.kt:207` (« not a minute before ») |
| **Compte** (`account`, existe depuis M2-15) | **Aucun mécanisme dans ce sprint.** Une ligne est créée à la première requête authentifiée, sans suppression ni échéance d'inactivité (M2-31) | Couvert par la condition P13 : aucune personne réelle ne se connecte avant `DELETE /me` |
| `delivery`, `checklist_share`, `device`, `subscription`, sauvegardes | Hors de ce sprint | — |

### 5.4 S1, S3, S4 et S10

| Point | État | Preuve |
| --- | --- | --- |
| **S1** (commentaire et nom) | **Fermé** | Aucun commentaire sur `NAME_WITHOUT_CONSENT` (contrainte et API) ; purge dans les transactions de `withdraw`, `anonymise`, `endNames`, `expire` et de la décision (`ReportModerationRepository.kt:100-104`) ; tests du job et de la modération |
| **S3** (purge avant Internet) | **Fermé** | Étape 4 (`ReportSteps.kt`) aux bornes de 90 jours, 30 jours après la décision et 12 mois, avec ses tests. L'ouverture de `POST /reports` seulement là où le job tourne est inscrite pour M2-37 dans les milestones |
| **S4** (limite partagée) | **Fermé sur les identifiants inventés (P9), rouvert par M1** sur un vrai lien | Deux seaux, `teamContact` sur chaque 429, lien secret hors du limiteur (`AnnouncementReportApiTests.kt:207-266`) |
| **S10** (identifiant, réponses) | **Fermé** | Clé étrangère validée (`V10:157-158`) ; cible par identifiant court seulement ; même 400 pour un identifiant inconnu, expiré, retiré, non publié ou mal formé ; course traduite (`ReportRepository.kt:70-77`) ; flux sans identifiant court ni UUID |

### 5.5 Journaux : conforme, avec M4 et M5

- **Tests au niveau `TRACE` racine** :
  - publication et mode essai, avec un nom refusé par la garde hors production (`AnnouncementLogsTests`) ;
  - corrections, retraits, lien de retrait et routes internes (`AnnouncementChangesLogsTests`) ;
  - lectures : page interne, flux, journal privé, recherche admin par identifiant court, file, décision (`AnnouncementReadLogsTests`) ;
  - personne de référence (`Fictif Référent-Secret`, `+32000000009`), code d'invitation et jeton (`PublisherLogsTests`) ;
  - job qui réussit et job qui échoue (`RetentionLogsTests`) ;
  - signalements (`ReportLogsTests`).
- **500 sans détail** : `ApiExceptionHandler.internalError` écrit le patron de route, jamais le chemin, et `describeSafely`, jamais un message (`ApiExceptionHandlerTests.kt:119`, `:133`).
- **Diagnostic du job sans message** : `diagnosis()` (`RetentionPassTest.kt:69`, `:98`).
- **`PSQLException.serverErrorMessage.detail`** : jamais lu, jamais renvoyé, jamais écrit (section 2).
- **CI** : l'étape des journaux d'`e2e.yml` couvre tous les conteneurs avec `Fictif|Zorbec|\+3200[0-9]|E2E-COMMENT-`.
- **Restent** : le chemin d'erreur du filtre (M4) et le démarrage au niveau `TRACE` (M5).

### 5.6 Mode essai : conforme

- Il n'écrit que `publisher.test_announcement_at` et sa ligne d'audit, et ne publie aucun événement (`PublisherAnnouncementService.kt:76-100`).
- Le nom doit commencer par `Fictif` dans tous les environnements, production comprise (`AnnouncementValidation.kt:326-328`).
- Le nom n'est ni stocké ni journalisé (test au niveau `TRACE` sur `/test`).

### 5.7 Code d'invitation et lien de retrait : conformes

| | Code d'invitation | Lien de retrait |
| --- | --- | --- |
| Secret | 12 caractères de Crockford, 60 bits, `SecureRandom` | 16 octets, 128 bits, `SecureRandom` |
| Stocké | `invitation_code_hash` seulement, effacé au rattachement et à la purge | `withdrawal_token_hash` seulement, effacé au retrait et à l'expiration (un second appel répond 404) |
| Montré | Une fois : `PublisherCreated`, `InvitationCodeView` | Une fois : `PublishedAnnouncement`, `WithdrawalLink` |
| Jamais journalisé | `toString()` masqués ; `PublisherLogsTests` | `toString()` masqués ; `AnnouncementLogsTests`, `AnnouncementChangesLogsTests` |
| Transport | Corps de `POST /me/invitation` | Corps des routes internes ; dans l'URL de la page `/retrait/{jeton}` d'Astro seulement |

**Obligations pour M2-29**, déjà implicites dans l'ADR 0005 et rappelées ici :
- `Referrer-Policy: no-referrer` et aucune ressource tierce sur `/retrait/…` ;
- l'affichage de la page n'écrit rien : un aperçu de lien WhatsApp ou un préchargement ne retire jamais l'annonce ;
- aucun journal d'accès.

### 5.8 Garde hors production : conforme

- `NonProductionNameGuard` ajoute `db/nonprod` aux emplacements de Flyway dans tous les environnements sauf `production` : `local`, `test`, `e2e` et aussi `staging` (`DeploymentTest.kt:126`).
- Le rappel `afterMigrate.sql` est idempotent, et il est présent sur la base de test (`AnnouncementTableTests.kt:261-288`).
- `Deployment.check` lie :
  - `production` et `staging` chacun à son projet Firebase exact, et refuse le projet de production ailleurs ;
  - les environnements locaux à `localhost`, et les autres à `https` sur un hôte public (`DeploymentTest.kt:21-116`, `:146`).
- L'horloge pilotée n'existe qu'en `e2e` (`@ConditionalOnProperty`), sous le jeton interne, et elle est cachée de l'OpenAPI.
- L'absence de la contrainte en production n'est vérifiée que par le test unitaire des emplacements. C'est suffisant ici : la vérification dans les deux sens sur l'hôte déployé est une condition de M2-37, déjà inscrite.
- Note pour M2-38 : une restauration de données réelles étiquetée autrement que `production` échouerait au démarrage, puisque la contrainte refuserait les vrais noms à son ajout. Cet échec est sûr, mais la procédure de restauration doit le dire.

### 5.9 Article 9 pour les publishers : décision de la spec M2-15 (section 2.2) acceptée, sans changement

- Le code ne stocke aucun consentement de publisher, et aucune revendication personnalisée chez Google.
- Les conditions de la revue du 2026-10-31 restent valables :
  - la notice d'information du portail avant la saisie du code (M2-24, L-01) ;
  - le consentement d'abonné pour tout compte qui s'abonne (M2-31) ;
  - les comptes sans rôle ni consentement supprimés après 24 heures, ou consentement dans la requête de création (M2-31) ;
  - l'avis de l'avocat (question A).

### 5.10 Registre des traitements

Brouillon en section 6.

### 5.11 Constats P1 à P14

| Constat | État dans le code | Preuve |
| --- | --- | --- |
| **P1** | **Fermé.** Aucun UUID ni heure de création sur une route sans compte : flux, page interne, aperçu et retrait par le lien, réponse d'un signalement (elle porte l'identifiant du signalement, jamais celui de l'annonce). Curseur public chiffré. Restent M2 et M3, deux fuites passives mineures, et le risque résiduel de corrélation dans le temps (question C pour l'avocat) | `AnnouncementFeedApiTests.kt:115-150`, `FeedCursorsTest.kt`, `InternalAnnouncementPageApiTests.kt:101` |
| **P2** | **Fermé.** `toString()` masqués sur tous les objets qui portent un nom, une personne de référence, un code, un jeton, un lien ou un corps de PATCH (`AnnouncementPatch` ne laisse pas sortir le nœud JSON). Tests au niveau `TRACE` | Section 5.5 |
| **P3** | **Fermé.** `verification_kind` (`BCE`, `MONITEUR`) et `verification_number` (10 chiffres) ; ligne purgée supprimée après 12 mois (étape 5b) | `V9:41-42`, `TableStepsTests.kt:161` |
| **P4** | **Fermé** dans le code. Reste la vérification dans les deux sens sur l'hôte (M2-37) | Section 5.8 |
| **P5** | **Fermé.** `InternalRouteFilter` est dans la chaîne, avant l'autorisation, sur l'objet `INTERNAL_PATHS` de la règle `permitAll`. Les variantes sont testées sans jeton et avec | `DenyByDefaultTests.kt:124-150`, `InternalWithdrawalApiTests.kt:204`, `:235-260` |
| **P6** | **Fermé.** Portée par `announcement.organization_id` pour les changements, le journal privé et les notifications | `AnnouncementChangeService.publisherOf`, tests `P6` de `PrivateLogApiTests`, `AnnouncementChangesApiTests`, `NotificationInboxApiTests` |
| **P7** | **Fermé** | `V10:130-139` |
| **P8** | **Fermé pour `action`** (liste fermée, `V9:84-89`). Pour `changed_fields`, l'ADR amendé a retenu une liste par cible dans le code, avec le motif de la base comme filet, au lieu du déclencheur sur `pg_attribute`. Accepté : aucune valeur ne peut entrer par l'API, et seul un SQL manuel pourrait écrire un mot en minuscules | `AuditLog.kt`, `AuditLogTableTests` |
| **P9** | **Fermé** sur les identifiants inventés ; voir M1 | `AnnouncementReportApiTests.kt:235` |
| **P10** | **Reporté** à M2-27b (spec M2-15, ligne 476). Aucune donnée réelle d'ici là | — |
| **P11** | **Fermé.** La formulation est reprise dans la spec et le commentaire de `RetentionBatches` | Section 4 |
| **P12** | **Fermé** | Section 4 |
| **P13** | **Fermé** : les conditions sont inscrites dans le tableau des points de revue des milestones (M2-24 à M2-38, L-01) | `docs/milestones/M0-M3.md` |
| **P14** | **Fermé.** Exemples OpenAPI fictifs (`Fictif Référent`, `+32000000001`, `UUUU-UUUU-UUUU`) ; sonde de locale de `V10` écrite avec `Fictif` et des lettres isolées en échappements Unicode | `Publisher.kt:379-381`, `V10:4-10` |

## 6. Registre des traitements (brouillon)

Ces fiches complètent le tableau de `docs/legal/revue-adr-0003-0007.md` (section 8) et la fiche des signalements de `docs/legal/m2-14-signalements.md` (section 5). Elles décrivent **l'état du code au sprint 3** : diffusion coupée, aucun email, aucun Sentry. L-01 les fusionnera dans le registre.

Rubriques communes à toutes les fiches :
- **Responsable** : à désigner (asbl ou SRL), avec une adresse « vie privée ». Le rôle de Janaza face aux mosquées et aux pompes funèbres (responsable, sous-traitant ou responsable conjoint) reste la question 3 de la revue des ADR.
- **Hébergement** : VPS, base et sauvegardes chez Hetzner Online GmbH (Allemagne) ou Scaleway SAS (France), choix en attente. Contrat de sous-traitance (article 28), aucun transfert.
- **CI (GitHub Actions)** : données fictives seulement (garde `check-fictitious-names.sh` et contrainte hors production). Ce n'est pas un sous-traitant de données réelles.

### T2 — Annonces de janaza (C1 à C6, E1, E3)

| Rubrique | Contenu |
| --- | --- |
| État | Existe (sprint 3), sans diffusion |
| Finalités | Publier les annonces des mosquées et pompes funèbres vérifiées ; page par lien court ; flux public des prières du jour et à venir ; journal privé de l'organisation ; relecture a posteriori par l'équipe ; masquage et retrait à la demande d'un proche |
| Base légale | Nom : consentement du proche, recueilli par le publisher, case versionnée (N8). Annonce anonyme : intérêt légitime à informer la communauté (article 6.1.f). À valider par l'avocat (questions 1 à 3 de la revue des ADR) |
| Personnes concernées | Le défunt (hors RGPD, considérant 27, mais protégé par N5). Les proches, que le nom de famille peut désigner. La personne qui publie (pseudonyme : `publisher_id`). Les lecteurs du flux : rien n'est conservé |
| Données | Nom consenti (2 à 80 lettres, sans chiffre) ; genre ; mosquée ; date, prière, heure estimée ; inhumation (type, cimetière ou pays) ; langue de la cérémonie ; case et version de son texte ; statut et horodatages ; identifiant court ; empreinte du jeton de retrait ; organisation et publisher. **Jamais** : cause du décès, photo, date de naissance, texte libre autre que le nom |
| Données sensibles | Conviction religieuse du défunt et, par le nom, possiblement de ses proches vivants (question 1 de la revue des ADR). Mesures : anonymat par défaut, durée courte du nom, aucune indexation |
| Source | Le publisher (portail, M2-25) ; le proche pour le masquage (signalement) et le retrait (lien secret) |
| Destinataires | Tout porteur du lien court : la page, et le nom jusqu'à la fin du lendemain de la prière. Le public sans compte : le flux, sans nom, sans identifiant court, sans UUID. Les publishers actifs de l'organisation : le journal privé. L'équipe : la modération. **Google : rien dans ce sprint.** À partir de M2-32 : l'UUID seul, dans le push (ADR 0004) |
| Transferts hors UE | Aucun pour ces données |
| Durées | Nom : jusqu'à la fin du lendemain de la prière, ou jusqu'au masquage, à l'anonymisation ou au retrait. Détails (genre, jeton, inhumation, pays, langue, heure) : jusqu'à J+7 ou au retrait. Ligne sans nom : 12 mois après la date de prière. Sauvegardes : 30 jours de plus au plus (M2-38) |
| Mesures | Contraintes et déclencheur de `V10` ; un seul constructeur de réponses ; flux limité au jour et à venir ; curseur chiffré ; routes internes sous jeton, refusées au proxy (M2-37) ; `no-store` et `X-Robots-Tag: noindex` ; journaux verrouillés à `INFO` et `toString()` masqués ; garde des noms fictifs hors production ; test canari |
| Position de recherche | Le flux reçoit `lat` et `lon` dans l'URL. Elles sont utilisées pour la requête, jamais stockées ni journalisées (aucun journal d'accès, ADR 0005). L'app (M3) arrondit à 3 décimales, environ 100 m, avant l'envoi |
| Droits | Famille : masquage immédiat par signalement, retrait par le lien secret, demande à l'équipe. Publisher : correction, anonymisation, retrait. Accès et rectification par l'adresse vie privée |
| DPIA | Oui (L-01) |

### T3 — Signalements d'annonce : changements depuis la fiche M2-14

| Rubrique | Ajout du sprint 3 |
| --- | --- |
| Finalités | Masquage automatique sur `NAME_WITHOUT_CONSENT` quand le nom est affiché ; information de l'équipe et de l'organisation par une notification interne (T10) |
| Données | Cible : identifiant court en entrée, UUID de l'annonce en base. Limites de débit en mémoire : clés `announcement:<uuid>` pendant 1 heure, et seaux globaux sans clé ; rien n'est journalisé |
| Destinataires | L'équipe, dans les routes admin (file, décision, effacement du commentaire). L'organisation n'apprend que le masquage (`NAME_MASKED`), jamais le commentaire ni l'identifiant du signalement |
| Durées | Commentaire sur une annonce : effacé au premier de ces événements : décision, retrait, anonymisation ou masquage, fin du nom, expiration. Un commentaire écrit après la fin du nom vit jusqu'à la décision ou l'expiration (P12). Ligne : 12 mois après l'envoi, ou avec l'annonce (12 mois après la prière), au premier des deux |
| Mesures | Seau réservé aux annonces vivantes (P9) ; seau `MASKING` à ajouter (M1) ; adresse de rôle de l'équipe sur chaque 429 |

### T5 — Comptes des publishers et de l'équipe, vérification (D2, E1, N7)

| Rubrique | Contenu |
| --- | --- |
| État | Existe (sprint 3) ; suppression du compte en M2-31, rectification de la personne de référence en M2-27b |
| Finalités | Permettre à une personne vérifiée de publier pour son organisation ; rattacher le compte par un code lu pendant l'appel ; confirmer le publisher après l'annonce d'essai (E1) ; porter le rôle admin en base |
| Base légale | Contrat avec l'organisation, ou intérêt légitime (question 6 de la revue des ADR). Article 9 : pas de consentement, une notice d'information (section 5.9, question A pour l'avocat) |
| Personnes concernées | Personnes de référence des organisations ; membres de l'équipe |
| Données | `account` : UID Firebase, langue, rôle admin, dernier jour d'activité, dates. `publisher` : nom et téléphone de la personne de référence ; méthode de vérification ; type et numéro de la référence (BCE ou numac). **Ce numéro peut désigner une personne physique** quand la pompe funèbre est une entreprise individuelle. S'y ajoutent l'admin qui a vérifié, l'empreinte du code et son échéance, les dates d'essai, de confirmation, d'échéance, de révocation et de purge. Aucun email avant M2-33, aucune pièce d'identité (R19) |
| Destinataires | La personne elle-même (`GET /me`, qui sert aussi d'export) ; l'équipe (vue admin des publishers). Jamais public |
| Sous-traitants | **Firebase Authentication** (Google LLC, États-Unis) : email, UID, IP et navigateur des connexions. Exception hors UE de l'ADR 0007 : cadre UE–USA (DPF) et clauses contractuelles types de Google. Aucune revendication personnalisée |
| Durées | Personne de référence : jusqu'à la révocation (immédiate), la fin de la vérification (12 mois), la suppression du compte, ou 30 jours après une invitation inutilisée. Ligne pseudonyme : 12 mois après la purge. Code : 72 heures, effacé au rattachement. Limite de débit des codes : 15 minutes en mémoire, sur l'UUID du compte. **Compte : aucun mécanisme avant M2-31** (suppression en un tap, 12 mois d'inactivité, suppression chez Google) ; d'où la condition P13 : aucune personne réelle avant `DELETE /me` |
| Mesures | Rôles lus en base à chaque requête ; code et jeton par empreinte seulement ; `toString()` masqués ; tests au niveau `TRACE` ; numéro de vérification sans lettre (10 chiffres) |

### T7 — Journal d'audit (E3)

| Rubrique | Contenu |
| --- | --- |
| État | Existe (sprint 3) |
| Finalités | Sécurité ; preuve du consentement au nom (R18 : quel texte, quand, par qui) ; preuve des retraits, masquages et décisions |
| Base légale | Intérêt légitime (article 6.1.f). Durée de la preuve : question B pour l'avocat |
| Données | Heure ; type d'acteur et identifiant pseudonyme : compte de l'équipe, ligne publisher, signalement, ou aucun pour un proche et pour le système. Action (liste fermée) ; cible ; **noms** des colonnes modifiées. **Jamais** une valeur, un nom, un email, un jeton, un commentaire ou une IP |
| Destinataires | L'équipe, par SQL sur le VPS seulement : aucune route ne lit `audit_log` |
| Durées | 12 mois, bornés par l'horloge de l'API et par celle de la base ; ajout seul (déclencheur) |

### T10 — Notifications internes (nouveau traitement)

| Rubrique | Contenu |
| --- | --- |
| État | Existe (sprint 3) ; emails en M2-33 |
| Finalités | Prévenir l'équipe d'un retrait par un proche, d'un masquage ou d'un signalement d'annonce (N9) ; prévenir l'organisation d'un retrait, d'un masquage ou d'une anonymisation par l'équipe |
| Base légale | Intérêt légitime (article 6.1.f) : traiter vite les demandes des familles |
| Données | Destinataire (équipe ou organisation), organisation, sorte, UUID de l'annonce, UUID du signalement (équipe seulement), dates de création et de lecture. **Aucun texte**, ni nom, ni commentaire. On ne garde pas qui a lu |
| Destinataires | L'équipe ; les publishers actifs de l'organisation qui a publié (P6) |
| Sous-traitants | Aucun dans ce sprint. M2-33 ajoute l'envoi d'emails (Brevo, UE), à inscrire ici |
| Durées | 90 jours ; supprimée avant avec son annonce, son signalement ou son organisation |

### T8 — Journaux techniques : ajout

- Les lignes du job peuvent contenir l'UUID d'une annonce, d'un signalement ou d'un publisher (P11), identifiants pseudonymes.
- Les journaux sont gardés N jours (M2-37, 7 jours proposés).
- Si l'appender Logback de Sentry est activé en M2-38, ces lignes partent chez Sentry. C'est l'exception encadrée de l'ADR 0007, à décrire ici.

## 7. Obligations pour les tâches suivantes

| Tâche | Obligation | Origine |
| --- | --- | --- |
| M2-23 (ou avant M2-37) | Seau `MASKING`, exemption de la limite par cible, plafond par identifiant court dans le seau « annonce » | M1 |
| M2-21 (avant M2-32) | Départager le flux sur `short_id` | M2 |
| M2-21 (avant M2-29) | `corrected` au lieu de `correctedAt` sur la page | M3 |
| M2-26 | Confirmation avant de régénérer le lien de retrait | Section 4 |
| M2-29 | `/retrait/…` : contact de l'équipe et chemin « Signaler » sur un jeton inconnu, `Referrer-Policy: no-referrer`, aucune écriture à l'affichage, aucune ressource tierce | Sections 4 et 5.7 |
| M2-37 | Aucun journal d'accès au proxy ni dans Astro ; adresse de rôle pour `JANAZA_TEAM_CONTACT_EMAIL` ; conditions P4, P5 et S3 déjà inscrites | Section 4 |
| M2-38 | Fils d'Ariane Sentry du portail sans chaîne de requête ni segment après `/announcements/` ; décision sur l'appender Logback (T8) ; procédure de restauration face à la garde hors production | Sections 4 et 5.8 |
| M3 (flux dans l'app) | Arrondir `lat` et `lon` à 3 décimales avant l'envoi | T2 |

## 8. Questions

**Pour le fondateur** :
1. **M1 maintenant ou plus tard ?** Je recommande de corriger M1 dans M2-23 (environ 0,25 DJ), pendant que le code des signalements est frais, plutôt qu'au sprint 4. C'est la seule façon de tenir la promesse « masquage immédiat, même la nuit » face à un proche qui s'y opposerait.
2. **Heure de correction sur la page (M3)** : la page doit-elle dire à quelle heure l'annonce a été corrigée, ou suffit-il d'afficher « Informations mises à jour » ? Je recommande la seconde option.

**Pour l'avocat** : pas de nouvelle question. Les questions A, B et C de la revue du 2026-10-31, et les questions 1, 3 et 6 de la revue des ADR, restent ouvertes et couvrent ce sprint.

## 9. Suite proposée

| Constat | À modifier | Tâche | Vérifié par |
| --- | --- | --- | --- |
| M1 | `report/ReportGlobalLimitFilter.kt`, `ReportRateLimiter.kt`, `ReportService.kt` ; tests `AnnouncementReportApiTests` | M2-23, ou avant M2-37 | Tests nommés en M1 ; revue privacy de M2-37 |
| M2 | `announcement/feed/AnnouncementFeedRepository.kt`, `AnnouncementFeedParams.kt`, `FeedCursors.kt` | M2-21, avant M2-32 | Test `P1 … order of their short ids` |
| M3 | `announcement/view/AnnouncementResponses.kt`, `announcement/rules/AnnouncementViews.kt`, contrat OpenAPI | M2-21, avant M2-29 | `OpenApiDocumentTests`, `InternalAnnouncementPageApiTests` |
| M4 | `report/ReportGlobalLimitFilter.kt` | M2-23 | Test au niveau `TRACE` avec un dépôt qui échoue |
| M5 | Nouveau test de démarrage au niveau `TRACE` | M2-23 | Revue `tech-lead` |
| Test du journal privé | `retention/AnnouncementStepsTests.kt:147` (note du lead) | M2-23 | Revue `tech-lead` |
| Registre | Fiches T2, T3, T5, T7, T8 et T10 | L-01 | privacy-officer |
