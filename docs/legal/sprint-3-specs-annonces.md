# Revue vie privée : specs du sprint 3, annonces sans diffusion (M2-15 à M2-23)

- **Statut** : brouillon
- **Date** : 2026-10-31
- **Rédigé par** : rôle `privacy-officer`, pour le fondateur. Ce n'est pas un avis juridique : ce brouillon doit être relu par un avocat avant la bêta publique (N8).
- **Périmètre** : branche `sprint-3`, commit `6a3a2a3`, **avant l'implémentation** :
  - `docs/specs/M2-15-comptes-et-roles.md` ;
  - `docs/specs/M2-16-M2-17-annonce-et-publication.md` ;
  - `docs/specs/M2-18-M2-19-corrections-et-retraits.md` ;
  - `docs/specs/M2-20-expiration-et-purge.md` ;
  - `docs/specs/M2-21-lecture-et-moderation.md` ;
  - `docs/specs/M2-23-recette-annonces.md`.
- **Références** :
  - ADR 0003, avec l'amendement du 2026-10-31 ;
  - ADR 0004 (points 1, 4, 8 et 11), ADR 0005 (points 2, 3 et 8), ADR 0007 ;
  - `docs/legal/revue-adr-0003-0007.md` (R1 à R24) et `docs/legal/m2-14-signalements.md` (S1 à S11).
- **Méthode** :
  - Pour chaque valeur sensible, on a suivi le chemin que décrivent les specs jusqu'à une réponse, un journal, une table annexe ou un tiers, puis on a noté l'échéance à laquelle elle disparaît. Les valeurs suivies : le nom du défunt, le commentaire d'un signalement, le jeton de retrait, le code d'invitation, la personne de référence et les identifiants d'annonce.
  - Le code existant n'a été lu que là où les specs s'appuient sur lui : `api/CursorPagination.kt` (`OpaqueCursor`), `api/SafeErrors.kt`, `security/FirebaseProperties.kt`, `report/ReportRateLimiter.kt`, les niveaux de journal d'`application.yaml`, `infra/compose.yaml` et l'étape des journaux d'`e2e.yml`.
  - Aucun test n'a été lancé.

## 1. Résumé

Sur l'essentiel, les specs tiennent les promesses de l'ADR 0003.
- **L'anonymat par défaut, le format du nom et l'interdiction d'ajouter un nom après la publication** sont garantis par la base.
- **Les deux échéances** sont des colonnes générées, appliquées à la lecture, même si le job est en retard.
- **Une annonce retirée ou expirée est toujours purgée.**
- **Le mode essai n'écrit rien.**
- **Les secrets** (code d'invitation, jeton de retrait) ne sont stockés que par leur empreinte, ne sont montrés qu'une fois et ne passent jamais dans une URL de l'API.
- **Les notifications internes** ne contiennent que des identifiants.
- **Le test canari** couvre tous les canaux de ce sprint.

Le risque principal vient d'une combinaison que personne n'avait encore regardée (P1) :
- le push envoie à Google l'UUID de l'annonce, et seulement lui (ADR 0004) ;
- le flux public sans compte renvoie ce même UUID, à côté de la mosquée et de la date.

L'UUID cesse donc d'être opaque pour Google, et la mosquée suivie par chaque appareil (article 9) devient déductible.

Les autres constats portent sur :
- des données de la personne de référence qui ne sont pas masquées dans les journaux (P2) ;
- une ligne pseudonyme gardée sans limite (P3) ;
- un environnement mal étiqueté qui désarme la garde des noms fictifs sans bruit (P4) ;
- le filtre de la route interne, qui doit couvrir exactement ce que Spring Security laisse passer (P5).

**Bilan** : 1 constat bloquant, 4 importants, 9 mineurs (section 4).
- **P1** change M2-21 avant son implémentation (environ 0,1 DJ).
- **P2 et P3** touchent M2-15, **en cours d'implémentation** : à transmettre tout de suite aux `backend-dev` (masquage de `referenceName` et `referencePhone`, format de `verification_reference` dans V9).
- **P4 et P5** entrent dans M2-16 et M2-19. Leur volet M2-37 va dans le tableau des points de revue des milestones.
- Les constats mineurs se traitent dans la tâche citée.

Sur les trois décisions laissées au privacy-officer (section 5) :
- pas de consentement de l'article 9 pour les comptes publisher et admin : **accepté avec conditions** ;
- codes d'invitation : **accepté** ;
- flux limité aux prières du jour et à venir : **accepté**, à condition de corriger P1.

## 2. Ce qui est déjà bien

- **Rôles en base, jamais dans le jeton.** Aucune revendication personnalisée n'est posée chez Firebase. Google n'apprend donc ni qu'un compte publie, ni pour quelle mosquée. `AdminPublisherView` ne montre ni l'empreinte du code, ni l'identifiant du compte rattaché.
- **Minimisation du compte.** Chaque colonne arrive avec son premier usage : aucun email avant M2-33, aucun consentement ni réglage d'abonné avant M2-31. Aucun champ de ce sprint n'est collecté avant de servir. `language` vaut `FR` tant que `PATCH /me` n'existe pas.
- **Trois portes, un seul composant.** `AnnouncementViews` filtre le nom sur `name_expires_at`, quel que soit le passage du job. `PublicAnnouncementItem` est une classe à part, sans nom, `shortId` ni publisher. Un test OpenAPI couvre chaque schéma atteignable sans sécurité.
- **Lien de retrait.** Le jeton passe dans le corps, l'aperçu n'écrit rien, et tous les cas d'échec répondent le même 404. Le second appel répond 404, puisque l'empreinte est purgée avec l'annonce.
- **Mode essai.** Il n'écrit aucune ligne d'annonce. Le nom doit commencer par `Fictif` dans tous les environnements, production comprise. Il n'est ni stocké, ni journalisé.
- **Erreurs sans valeur.** 400 groupés sans écho, 409 à détail fixe, contraintes traduites par leur nom, déclencheurs sans valeur. `logServerErrorDetail=false` est en place, ainsi que `log_error_verbosity=terse` côté PostgreSQL et les journaux de Spring, Tomcat et JDBC verrouillés à `INFO` (S2 et S8, déjà dans le code).
- **Job robuste.** Lots avec `SKIP LOCKED`, reprise ligne par ligne, diagnostic sans message, double borne d'horloge pour l'audit. Les tests couvrent les bornes, les changements d'heure, la concurrence et l'idempotence.
- **Révocation.** La personne de référence et le code sont purgés dans la transaction de la révocation, et le job sert de filet.
- **Le canari** couvre le flux, la page interne, les routes publisher et admin, `audit_log`, `report.comment`, `internal_notification`, le faux FCM et les journaux de tous les conteneurs.

## 3. Points de la revue M2-14 : état

| Point | État dans les specs | Preuve à apporter en M2-23 (dans le code) |
| --- | --- | --- |
| **S1** (commentaire et nom) | **Fermé.** Aucun commentaire sur `NAME_WITHOUT_CONSENT` (contrainte de V7). Purge dans la transaction du retrait (publisher, équipe, proche), de l'anonymisation (publisher, équipe, signalement), des étapes 1 et 2 du job, et de la décision de l'équipe. Le canari porte un commentaire avec le nom. Seul reste un écart de formulation dans l'ADR (P12) | Tests de M2-18 à M2-21 ; canari, ligne `report.comment` |
| **S3** (purge avant Internet) | **Fermé.** Étape 4 du job, avec les bornes 90 jours, 30 jours après la décision et 12 mois. La définition de « fini » de M2-37 interdit d'ouvrir `POST /api/v1/reports` sans le job (M2-20, section 9). La décision du fondateur du 2026-10-29 (30 jours après la décision) est appliquée | Tests de M2-20 ; liste de M2-37 |
| **S4** (limite partagée) | **Fermé sur le fond.** Deux seaux, extension `teamContact` sur un 429, lien secret hors du limiteur. Durcissement proposé en P9 | Test « 61e signalement d'annonce » |
| **S10** (identifiant, réponses) | **Fermé.** Clé étrangère validée, cible par identifiant court, même 400 dans tous les cas, course à l'échéance traduite, flux sans `shortId`. Le flux expose en revanche l'UUID, ce qui pose un autre problème (P1) | Tests de M2-19 et M2-21 |

## 4. Constats

### P1 — Le flux public renvoie l'UUID que le push transmet à Google (bloquant, M2-21 avant implémentation)

- **Où** :
  - M2-21, section 2 (`PublicAnnouncementItem`) et section 3 (élément `id`, curseur « sur ces trois valeurs ») ;
  - `api/CursorPagination.kt` : `OpaqueCursor` encode `sorte|clé|id` en base64url, ce qui se décode sans clé ;
  - ADR 0004, point 4 (`data.a` et `collapse_key` valent l'UUID de l'annonce) ; ADR 0007, points 3 et 4.
- **Risque** :
  - Google reçoit l'UUID de l'annonce dans chaque push. Le flux sans compte renvoie ce même UUID, dans `id` et dans le curseur, avec la mosquée, la date, la prière, l'heure et le genre.
  - Une simple jointure révèle donc à Google la mosquée que suit chaque appareil (article 9) et la date de la janaza. L'ADR 0007 (point 4) promet que ces données ne lui parviennent jamais.
- **Changement demandé** :
  1. **M2-21, section 3** : retirer `id` de l'élément du flux. Section 2 : « `PublicAnnouncementItem` n'a ni champ de nom, ni `shortId`, ni identifiant de publisher, **ni UUID d'annonce, ni heure de création ou de publication** ». L'UUID v7 contient l'heure de création à la milliseconde : une heure de création publique permettrait la même jointure.
  2. **M2-21, section 3 : le curseur du flux public ne révèle ni l'UUID ni l'heure de création.** Le plus simple est de le chiffrer :
     - AES-GCM, avec une clé de 256 bits tirée au démarrage et gardée en mémoire ;
     - après un redémarrage, un ancien curseur reçoit le 400 « unknown or corrupted cursor » qui existe déjà, et le client repart de la première page ;
     - les curseurs des routes publisher et admin restent tels quels.
  3. **ADR 0003, point 4** (amendement) : « Aucune route sans compte ne renvoie l'UUID d'une annonce, ni son heure de création : c'est l'identifiant que voit Google (ADR 0004, point 4). » Si l'app a besoin d'une clé stable pour sa liste (question 1), prévoir une colonne publique tirée au hasard, sans lien avec l'UUID.
  4. **Tests** :
     - `C3 N5 public routes never return a name nor a short id` vérifie aussi que ni le corps, ni le curseur décodé en base64url ne contiennent l'UUID de l'annonce (texte ou 16 octets) ;
     - le contrôle OpenAPI vérifie la liste exacte des propriétés de `PublicAnnouncementItem` ;
     - le canari (M2-23, section 4) ajoute une ligne : « UUID des annonces A à D : jamais dans le flux public ».
  5. **M2-21, section 11** : ajouter deux obligations pour les tâches suivantes.
     - M2-32 : l'accusé de réception répond 404 si le compte n'a pas de ligne `delivery` pour cette annonce (ADR 0003, point 4). Sinon, un UUID connu ouvrirait le nom.
     - M2-29 : ni la page, ni le `.ics` (champ `UID` compris), ni le texte de partage ne portent l'UUID.
  - **Risque résiduel**, pour la DPIA : quelqu'un qui surveille le flux peut encore rapprocher une rafale de push de l'apparition d'une annonce. Ce rapprochement demande un effort actif, alors que la jointure directe n'en demande aucun.

### P2 — La personne de référence, le corps du lien de retrait et le corps du PATCH ne sont pas masqués dans les journaux (important, M2-15 tout de suite, puis M2-17 à M2-19)

- **Où** :
  - M2-15, sections 5.2, 5.3 et 8 : seul le code d'invitation est masqué et testé ;
  - M2-18-M2-19, section 2 (`ObjectNode`), section 7 (`{ "token" }`) et section 11 ;
  - M2-16-M2-17, section 5.4 (`withdrawalUrl`).
- **Risque** :
  - `referenceName` et `referencePhone` (corps admin, vue admin, `GET /me`), le jeton des routes internes et le corps du PATCH ne sont protégés que par le verrou des niveaux de journal. Pour le PATCH, `ObjectNode.toString()` imprime tout le JSON, nom compris.
  - Une ligne de journal ajoutée par un développeur ou le message d'une exception suffit à les écrire.
- **Changement demandé** :
  - **`toString()` masqué** (`<redacted>`) sur :
    - le corps de `POST /api/v1/admin/publishers` (`referenceName`, `referencePhone`) ;
    - la ligne et les vues du publisher ;
    - les réponses qui portent `invitationCode` ou `withdrawalUrl` ;
    - le corps `{ "token" }` des deux routes internes de retrait.
  - **PATCH** : le `ObjectNode` ne sort pas de `AnnouncementPatch.parse`. Le résultat a un `toString()` masqué, et aucune exception ne cite le nœud.
  - **Tests au niveau `TRACE` racine** :
    - M2-15 : un nom de référence marqué (`Fictif Référent-Secret`) et un téléphone marqué ;
    - M2-17 : la réponse 201, avec `withdrawalUrl` ;
    - M2-18 : un PATCH 200 et un PATCH 400 avec `deceasedName` ;
    - M2-19 : les deux routes internes, avec un jeton valide et un jeton inconnu.
  - **Données de test** : des téléphones de la forme `+3200…`, impossibles en Belgique puisqu'un numéro national ne commence pas par 0 après l'indicatif. devops ajoute le motif `+3200` à l'étape des journaux d'`e2e.yml`.

### P3 — La ligne `publisher` pseudonyme est gardée sans limite, avec un champ libre (important, M2-15 tout de suite, puis M2-20)

- **Où** :
  - M2-15, section 3 : « The pseudonymous row stays », et `verification_reference`, texte libre de 200 caractères ;
  - M2-20, section 3.5 ; ADR 0003, point 7.
- **Risque** :
  - Après la purge, la ligne garde pour toujours l'organisation, l'admin qui a vérifié, les dates et une référence en texte libre. On peut y taper un nom ou un numéro de pièce d'identité (R19).
  - Une donnée pseudonyme reste une donnée personnelle (considérant 26), soumise à la limitation de la conservation (article 5.1.e).
- **Changement demandé** :
  1. **M2-20** : une étape « publishers purgés » supprime la ligne 12 mois après `purged_at` (`DELETE … WHERE purged_at <= :cutoff12Months`, par lots, audit `PUBLISHER_DELETED`). Rien ne casse :
     - `announcement.publisher_id` passe à `NULL`, et le journal privé se lit par `organization_id` ;
     - les lignes d'audit de ce publisher ont déjà 12 mois et ont été supprimées.
  2. **M2-15, migration V9** : remplacer le texte libre par deux colonnes, sans lettre possible dans le numéro :
     - `verification_kind` : `BCE` ou `MONITEUR_BELGE` ;
     - `verification_number` : un numéro BCE normalisé (`^[01][0-9]{3}\.[0-9]{3}\.[0-9]{3}$`) ou un numac du Moniteur (`^[12][0-9]{9}$`). Formats à confirmer par l'architecte.

     Aucun nom ne peut alors y entrer, ni un numéro de registre national, qui a 11 chiffres.
  3. **ADR 0003, point 7**, ligne « Personne de référence » : ajouter « ou 30 jours après l'échéance d'une invitation jamais utilisée » (déjà prévu par M2-20) et « la ligne pseudonyme est supprimée 12 mois après la purge ».
  4. **M2-31** : la suppression du compte purge la personne de référence dans la même transaction. L'étape du job reste le filet.

### P4 — Un environnement mal étiqueté retire la garde des noms fictifs, ou bloque les vrais noms, sans bruit (important, M2-16, M2-37)

- **Où** : M2-16-M2-17, sections 3.1 et 3.2 ; M2-20, section 8.
- **Risque** :
  - Le seul contrôle de cohérence (« projet Firebase de test ou non ») ne distingue pas le staging de la production.
  - Un staging étiqueté `production` n'a plus de garde : de vrais noms peuvent y entrer, contre `CLAUDE.md`.
  - Une production étiquetée `staging` refuse chaque vrai nom, y compris la nuit. La contrainte reste en base après la correction de l'étiquette, puisque le callback ne fait qu'ajouter.
- **Changement demandé** :
  1. **M2-16 : lier l'environnement à un projet Firebase exact.**
     - `production` exige `PRODUCTION_PROJECT_ID` (une constante, dont le nom définitif est fixé en M2-37) ;
     - `staging` exige `STAGING_PROJECT_ID` ;
     - le projet de production est refusé dans tout autre environnement.
  2. **M2-16 : lier l'environnement à `JANAZA_PUBLIC_BASE_URL`**, vérifié au démarrage.
     - `local`, `test` et `e2e` exigent un hôte `localhost` ou `127.0.0.1` ;
     - `staging` et `production` exigent `https` et un autre hôte ;
     - une instance déployée ne peut donc jamais être `e2e` (horloge pilotée) ni `local`.
  3. **M2-37** :
     - la vérification du déploiement va dans les deux sens : contrainte absente en production, présente en staging ;
     - la procédure d'exploitation dit comment retirer la contrainte d'une base de production qui l'aurait reçue par erreur, une fois l'étiquette corrigée.
  - **Horloge pilotée** (question posée) : avec les points 1 et 2, elle n'existe qu'en `e2e`, sur un poste local ou en CI. Les gardes de la spec sont justes : bean conditionnel, projet de test, jeton interne, test sous `test` et `production`, `WARN` au démarrage. Le point 2 ferme le dernier cas, celui d'une production étiquetée `e2e`.

### P5 — Porte du nom par la route interne : le filtre du jeton doit couvrir exactement ce que Spring Security laisse passer (important, M2-19, M2-21, M2-37)

- **Où** : M2-18-M2-19, section 7.1 ; M2-15, section 4.1 (`/api/v1/internal/**` public pour Spring Security) ; M2-21, section 4.
- **Risque** :
  - `GET /api/v1/internal/announcements/{shortId}` renvoie le nom. Spring Security la laisse passer (`permitAll`), et seul un filtre distinct la garde.
  - Si ce filtre teste le chemin autrement que la règle `permitAll`, une requête peut passer l'un sans l'autre : préfixe sur l'URI brute, barre finale, `/api/v1/internal` sans barre. Le reverse proxy reste alors la seule barrière.
- **Changement demandé** :
  1. `InternalRouteFilter` est dans la chaîne de sécurité, avant l'autorisation. Il utilise la même constante `RequestMatcher` que la règle `permitAll` (`INTERNAL_PATHS`, incluse dans `PUBLIC_PATHS`).
  2. **Tests sans l'en-tête** : ces variantes ne répondent jamais 200 (404, ou le refus du pare-feu) :
     - `/api/v1/internal` et `/api/v1/internal/` ;
     - `/api/v1/internal/announcements/AbCdEfGhIj/` ;
     - `/api/v1//internal/…`, `/api/v1/%69nternal/…` et `/api/v1/internal;x=1/…`.
  3. **M2-37** :
     - le port du backend n'est pas publié sur l'hôte ;
     - le proxy refuse ces variantes depuis l'extérieur, ce qui se vérifie à la mise en service ;
     - une procédure décrit la rotation de `JANAZA_INTERNAL_TOKEN`.

### P6 — La portée d'un publisher suit l'organisation qui publie, jamais la mosquée de la prière (mineur, M2-18, M2-21)

- **Où** : M2-18-M2-19, sections 3 à 6 ; M2-21, sections 5 et 8 (« les annonces des organisations dont le compte est publisher actif »).
- **Risque** : si la portée suivait aussi `mosque_id`, une mosquée verrait dans son journal privé les noms des annonces d'une pompe funèbre. Elle pourrait aussi les corriger, les rendre anonymes ou les retirer.
- **Changement demandé** : écrire dans les deux specs « par `announcement.organization_id`, jamais par `mosque_id` ». Ajouter un test : le publisher de la mosquée reçoit 404 sur l'annonce publiée par une pompe funèbre pour sa mosquée, et ne la voit ni dans son journal, ni dans ses notifications.

### P7 — La preuve du consentement reste modifiable après la publication (mineur, M2-16)

- **Où** : M2-16-M2-17, section 2, déclencheur `announcement_update_rules`.
- **Risque** : `consent_text_version`, `published_at` et `publisher_id` forment la preuve de R18 : quel texte, quand, par qui. Le déclencheur ne les protège pas, et un bogue pourrait les réécrire.
- **Changement demandé** : une fois l'annonce sortie de `DRAFT`, le déclencheur refuse :
  - tout changement de `consent_text_version` et de `published_at` ;
  - tout changement de `publisher_id`, sauf vers `NULL` (suppression de la ligne publisher, P3).

  Un test par cas.

### P8 — `audit_log` : la base accepte une valeur écrite en minuscules (mineur, M2-15)

- **Où** : M2-15, section 3 (`changed_fields`, `action`) et section 7.
- **Risque** : `{fictif}` ou `{mohamed}` respectent le motif `^[a-z][a-z_]{0,62}$`, et `MOHAMED` celui d'`action`. Seule l'énumération Kotlin empêche une valeur d'entrer dans une table gardée 12 mois.
- **Changement demandé** :
  - un déclencheur `BEFORE INSERT` vérifie que chaque élément de `changed_fields` est une colonne de la table désignée par `target_kind` (lecture de `pg_attribute`) ;
  - `action` passe en liste fermée (`CHECK (action IN (…))`), étendue par la migration de chaque tâche qui ajoute une action.

### P9 — S4 : des identifiants inventés peuvent remplir le seau « annonce » (mineur, M2-19)

- **Où** : M2-18-M2-19, section 10.3.
- **Risque** : le classement repose sur la seule présence de `announcementShortId`. Un script qui envoie des identifiants au bon format, mais inventés, vide le seau des familles, et le masquage du nom redevient impossible la nuit.
- **Changement demandé** :
  - ne compter dans le seau « annonce » que les signalements dont l'identifiant court désigne une annonce publiée et vivante (résolution par l'index unique) ;
  - tout le reste, identifiants inconnus compris, va dans l'autre seau ;
  - chaque requête reste comptée une fois, et la limite par IP du proxy (M2-37) reste la première barrière.

### P10 — Aucun moyen de rectifier la personne de référence (mineur, M2-15)

- **Où** : M2-15, section 5.3.
- **Risque** : un nom mal saisi ou un téléphone changé ne se corrige qu'en révoquant puis en recréant le publisher. Il faut alors refaire la vérification et l'annonce d'essai, ce qui décourage la rectification (article 16).
- **Changement demandé** : au choix,
  - ajouter `PATCH /api/v1/admin/publishers/{id}` (`referenceName`, `referencePhone`), avec un audit `PUBLISHER_CORRECTED` et un 409 si la ligne est purgée ;
  - ou écrire dans la spec qu'en V1, la rectification passe par une révocation et une recréation.

### P11 — Dans le journal du job, l'UUID d'un publisher est une donnée pseudonyme (mineur, M2-20)

- **Où** : M2-20, section 4 (« L'UUID interne … n'est pas une donnée personnelle »).
- **Risque** : une ligne `publisher` désigne une personne, donc son UUID dans un journal est une donnée pseudonyme. La phrase de la spec risque d'être reprise telle quelle dans le registre.
- **Changement demandé** :
  - remplacer la phrase par : « identifiant pseudonyme, jamais un identifiant de compte, utile à l'exploitation ; les journaux du conteneur sont gardés au plus N jours (M2-37, registre T8) » ;
  - garder l'UUID ;
  - fixer N en M2-37 (la revue des ADR propose 7 jours).

### P12 — Un commentaire écrit après la fin du nom survit au nom (mineur, ADR 0003)

- **Où** : M2-18-M2-19, section 9 ; ADR 0003, amendement du 2026-10-29 (« Il ne survit jamais au nom qu'il pourrait contenir »).
- **Risque** : après un masquage, une famille qui demande aussi le retrait écrira souvent le nom dans le commentaire. Ce commentaire reste jusqu'à la décision ou l'expiration, soit 7 jours au plus, alors que l'ADR promet le contraire.
- **Changement demandé** :
  - corriger la phrase de l'ADR : « Le commentaire est effacé au premier de ces événements : décision de l'équipe, retrait, passage à l'anonymat, fin du nom, expiration. Un commentaire écrit après la fin du nom vit jusqu'à la décision ou l'expiration. » ;
  - consigne de l'équipe (M2-28) : décider les signalements d'annonce en premier ;
  - le paragraphe de la politique de confidentialité (`m2-14-signalements.md`, section 7.3) reste juste.

### P13 — Conditions à tenir avant la première donnée réelle (mineur, planification : M2-24, M2-31, M2-33, M2-37, M2-38)

- **Où** : M2-15, section 9 ; M2-16-M2-17, section 5.1 (`ConsentText.CURRENT_VERSION`) ; M2-18-M2-19, section 8 ; M2-20, sections 4 et 7.
- **Risque** : quatre promesses dépendent de tâches ultérieures. Si le calendrier glisse, une personne réelle pourrait se connecter sans pouvoir supprimer son compte, ou une famille consentir sur un texte provisoire.
- **Changement demandé** : ajouter au tableau des points de revue des milestones (le lead) :
  - **Aucune personne réelle ne se connecte avant `DELETE /me` (M2-31).** La démonstration du portail aux mosquées (sprint 4) se fait sur la pile locale, avec des comptes fictifs.
  - **Le texte de la case de consentement au nom est validé (L-01)** et reçoit une nouvelle version avant la première annonce réelle. `"2026-10-28"` reste la version provisoire.
  - **N9 (retrait traité en moins d'une heure en journée)** suppose qu'un signalement `WITHDRAWAL_REQUEST` alerte l'équipe : par les emails de M2-33, lus dans `internal_notification`, ou par une vérification manuelle planifiée. L'un ou l'autre est en place avant la bêta.
  - **La sonde de M2-38** alerte aussi quand la ligne `retention.pass` compte `skipped > 0`.

### P14 — Exemples et sondes : des valeurs manifestement fictives (mineur, M2-15, M2-16)

- **Où** : M2-16-M2-17, section 2 (garde de locale de V10, qui teste un nom arabe et turc complet) ; exemples des specs, repris dans l'OpenAPI que `/v3/api-docs` publie aussi en production.
- **Risque** :
  - La sonde est un nom complet réaliste, dans du code principal que la garde de CI ne lit pas.
  - Les exemples OpenAPI (téléphone `+32470000000`, code d'invitation valide) sont publics en production.
- **Changement demandé** :
  - écrire la sonde avec des échappements Unicode de lettres isolées, précédés de `Fictif`. Par exemple `U&'Fictif \0627\0628\062A \0130\00D6\00C7'` pour le test des lettres, et des échappements pour le test des chiffres arabes-indiens ;
  - dans l'OpenAPI : des noms `Fictif …`, des téléphones `+3200…`, et un code d'invitation d'exemple hors alphabet, comme `UUUU-UUUU-UUUU` (le `U` n'est pas dans l'alphabet de Crockford).

## 5. Décisions laissées au privacy-officer

### 5.1 Pas de consentement de l'article 9 pour les comptes publisher et admin (M2-15, section 2.2) : accepté, avec conditions

**Comptes admin** : accepté sans réserve. Ce sont les membres de l'équipe Janaza. Le compte sert leur mission, sur la base de leur contrat ou de leur engagement bénévole, et il ne dit rien de plus que leur appartenance à l'équipe.

**Comptes publisher** : accepté pour la conception, sous réserve de l'avis de l'avocat sur la base juridique (question A).
- **Pourquoi l'article 9 se pose** : le compte relie une personne à une mosquée, ou à une pompe funèbre musulmane. Selon la Cour de justice, une donnée qui révèle indirectement une conviction est une donnée sensible (CJUE, C-184/20, *OT*, 1er août 2022 ; C-252/21, *Meta Platforms*, 4 juillet 2023 ; références à confirmer par l'avocat).
- **Pourquoi une case de consentement n'apporterait rien** :
  - la personne agit pour son organisation, et sans compte, l'organisation ne peut pas publier. Un consentement dont dépend l'accès au service est fragile (article 7.4) ;
  - les données sont minimales, et aucune n'est utilisée pour connaître une conviction.
- **Piste à faire valider** : l'article 9.2.e quand la personne est le contact public de la mosquée. Dans les autres cas, l'avocat dira si une information claire suffit, ou si un consentement reste nécessaire. Si c'est le cas, une case au moment de saisir le code coûte peu, et peut s'ajouter plus tard.

**Conditions** :
1. **Notice d'information dans le portail**, avant la saisie du code d'invitation (L-01, M2-24). Ce n'est pas une case de consentement. Brouillon FR :

   > Ce portail sert à publier les annonces de janaza de votre organisation. Nous enregistrons votre nom et votre téléphone de personne de référence, le lien entre votre compte et l'organisation, et les actions faites en son nom (journal gardé 12 mois). Votre adresse email et votre connexion sont gérées par Google (Firebase), aux États-Unis. Publier pour une mosquée peut laisser deviner une conviction religieuse : ces données servent uniquement au portail, nous ne les transmettons à personne, et votre nom et votre téléphone sont effacés quand votre accès prend fin. Pour les corriger ou les effacer : [adresse vie privée].

   NL : brouillon à écrire avec le texte final, puis à faire relire par un locuteur natif. AR et TR : à traduire.
2. **Abonnements** : un compte publisher qui s'abonne donne le consentement d'abonné, comme tout autre compte (M2-15, section 2.2, déjà écrit). M2-31 et M2-32 l'exigent pour chaque abonnement et chaque appareil, sans exception pour les publishers.
3. **Comptes sans rôle (M2-31)** : avoir un compte Janaza laisse déjà deviner une appartenance (ADR 0007). Un compte qui n'a ni rôle, ni consentement ne doit donc pas durer. Deux possibilités :
   - le consentement est enregistré dans la requête qui crée le compte ;
   - ou ce compte est supprimé après 24 heures, comme les orphelins Firebase.
4. **Registre et DPIA** : ce traitement prend la ligne T5 du registre, avec la base proposée, et une section de la DPIA (L-01).
5. **Rien chez Google** : aucune revendication personnalisée, jamais, ni rôle, ni organisation (ADR 0007, point 4). C'est déjà le cas, et la règle doit le rester.

### 5.2 Codes d'invitation : 72 heures, 60 bits, SHA-256 seul, limite de débit (M2-15, section 2.1) : accepté

**Pourquoi c'est suffisant** :
- Avec la limite globale de 30 essais par minute, 72 heures permettent au plus 129 600 essais. Contre 2^60 ≈ 1,2 × 10^18 codes possibles, la probabilité de trouver un code en attente est d'environ 10^-13.
- SHA-256 sans sel suffit :
  - le secret est aléatoire, donc aucun dictionnaire ne s'applique ;
  - il vit 72 heures au plus, et il est effacé dès qu'il sert ;
  - un hachage lent n'apporterait rien.
- Si la base fuit pendant qu'un code est en attente, retrouver ce seul code demande jusqu'à deux ans de calcul sur une carte graphique (environ un an en moyenne), bien plus que ses 72 heures de validité. Et ce code ne donne qu'un accès sans `trusted_at`.

**Conditions** :
1. **Ni URL, ni journal** : le code passe dans le corps seulement, et ne figure ni dans un journal, ni dans un `toString()` (spec, et P2 pour les réponses admin).
2. **Portail admin (M2-27)** : il affiche le code une fois et ne le garde nulle part (ni `localStorage`, ni corps de réponse dans une trace Sentry du portail). L'équipe ne le lit qu'à la personne vérifiée pendant l'appel.
3. **Lien entre le compte et la personne** : l'équipe pose `trusted_at` seulement si l'annonce d'essai a été faite **pendant l'appel**, par le compte que la personne vient de rattacher. Elle s'en assure avec l'heure de `PUBLISHER_LINKED` dans `audit_log`, sans colonne de plus. Si quelqu'un d'autre a utilisé le code, la vraie personne reçoit le 400 : l'équipe révoque et recrée le publisher.
4. **Limite globale** : un tiers peut épuiser le seau global. C'est acceptable : le code n'est pas consommé, la personne réessaie une minute plus tard, ou l'équipe en crée un nouveau.
5. **Limite par compte** : elle est tenue en mémoire, sur l'UUID du compte, avec une table bornée comme `ReportRateLimiter`, et elle n'est jamais journalisée.
6. **Invitation jamais utilisée** : la personne de référence est purgée 30 jours après l'échéance de l'invitation. Cette règle doit entrer dans l'ADR 0003 (P3).

### 5.3 Flux public limité aux prières du jour et à venir (M2-21, section 3) : accepté, avec P1

**Pourquoi** :
- C'est une limitation de la finalité : le flux sert à se rendre à une prière. C'est aussi la lettre de C5 (« aucun historique public »).
- Une annonce passée reste lisible sur sa page jusqu'à J+7, pour qui a le lien.
- Le flux devient moins utile à un aspirateur.

**Conditions** :
1. **Filtre sur chaque page** : le prédicat `prayer_date >= aujourd'hui` (date de Bruxelles) s'applique sur chaque page, quel que soit le curseur. Un curseur ancien ou fabriqué ne doit jamais lister le passé, et un test le vérifie.
2. **P1 corrigé** : sans UUID ni heure de création dans le flux ou le curseur. Le curseur chiffré de P1 empêche aussi d'en fabriquer un.
3. **Limite de débit** : l'écart avec le pré-mortem 4 (pas de `TokenBucket` dans le backend) n'est acceptable que parce que le flux ne porte ni nom, ni identifiant court, ni UUID. La limite par IP du proxy (M2-37) reste une condition avant toute ouverture sur Internet.

## 6. Questions

**Pour le fondateur** :
1. **Identifiant des éléments du flux (P1)** : l'app (M3) a-t-elle besoin d'un identifiant stable pour les éléments du flux public ? Si non, on retire `id`, ce que je recommande. Si oui, on ajoute une clé publique tirée au hasard, distincte de l'UUID transmis par le push.
2. **Ligne publisher purgée (P3)** : d'accord pour la supprimer 12 mois après sa purge ? On perd au-delà de 12 mois l'historique « qui a vérifié cette organisation, et quand ». La fiche de l'organisation garde `verified_at` et `verified_by`.
3. **Article 9 et démonstration (5.1, P13)** : d'accord pour garder le portail sans case de consentement de l'article 9 en attendant l'avis de l'avocat ? Et pour une démonstration du portail du sprint 4 sur la pile locale, avec des comptes fictifs seulement ?
4. **N9 avant M2-33 (P13)** : avant les emails de M2-33, qui regarde la file des signalements en journée, et à quelle fréquence, pour tenir le délai d'une heure de N9 ?

**Pour l'avocat** :

A. **Base de l'article 9 pour les publishers** : quelle base retenir pour les personnes qui publient au nom d'une mosquée ? L'article 9.2.e convient-il quand la personne est le contact public de la mosquée ? Dans les autres cas, une notice d'information suffit-elle, s'agissant d'une inférence incidente, ou faut-il un consentement malgré l'article 7.4 ?

B. **Preuve du consentement au nom** : elle repose sur `audit_log` (auteur, heure) et la ligne d'annonce sans nom (version du texte), gardés 12 mois. Est-ce suffisant face à une plainte tardive d'une famille, compte tenu des délais de prescription belges ? Ou faut-il garder plus longtemps une preuve minimale (identifiant du publisher, date, version du texte, sans nom) ?

C. **Corrélation résiduelle (P1)** : après P1, il reste possible de rapprocher dans le temps une rafale de push et l'apparition d'une annonce dans le flux public. Faut-il la décrire comme un transfert de données de l'article 9 vers Google, ou comme un risque résiduel de la DPIA ?

## 7. Suite proposée

| Constat | À modifier | Tâche | Vérifié par |
| --- | --- | --- | --- |
| P1 | M2-21, sections 2, 3 et 11 ; M2-23, section 4 ; ADR 0003, point 4 | M2-21 | Test par route publique, contrat OpenAPI, canari (M2-23) |
| P2 | M2-15, sections 5 et 8 ; M2-16-M2-17, section 9 ; M2-18-M2-19, sections 2, 7 et 11 ; `e2e.yml` | M2-15 (tout de suite), M2-17 à M2-19 | Tests `TRACE`, étape des journaux de l'e2e |
| P3 | M2-15, sections 3 et 5.3 ; M2-20, sections 1 et 3.5 ; ADR 0003, point 7 | M2-15 (tout de suite), M2-20, M2-31 | `PublisherTableTests`, tests de M2-20 |
| P4 | M2-16-M2-17, section 3.1 ; M2-20, section 8 | M2-16, M2-37 | Tests de démarrage, vérification du déploiement |
| P5 | M2-18-M2-19, section 7.1 ; M2-15, section 4.1 | M2-19, M2-37 | Tests des variantes, mise en service du proxy |
| P6 | M2-18-M2-19, section 3 ; M2-21, sections 5 et 8 | M2-18, M2-21 | Test de portée |
| P7 | M2-16-M2-17, section 2 | M2-16 | `AnnouncementTableTests` |
| P8 | M2-15, sections 3 et 7 | M2-15 | `AuditLogTableTests` |
| P9 | M2-18-M2-19, section 10.3 | M2-19 | Test des seaux |
| P10 | M2-15, section 5.3 | M2-15 ou M2-27 | Test de l'endpoint, ou spec |
| P11 | M2-20, section 4 | M2-20, M2-37 | Registre (T8) |
| P12 | ADR 0003, amendement du 2026-10-29 ; consignes de M2-28 | architect | Revue M2-23 |
| P13 | Tableau des points de revue de `docs/milestones/M0-M3.md` | lead | M2-37, M2-39 |
| P14 | M2-16-M2-17, section 2 ; annotations OpenAPI | M2-15, M2-16 | Revue `tech-lead` |

Le registre des traitements sera écrit avec la revue de M2-23 (`docs/legal/m2-23-annonces.md`) : annonces (T2), signalements d'annonce (T3), publishers (T5), journal d'audit (T7), et une nouvelle entrée pour les notifications internes.
