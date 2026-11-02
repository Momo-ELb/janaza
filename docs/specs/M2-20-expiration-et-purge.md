# M2-20 — Job horaire d'expiration et de purge, journal privé de 12 mois, horloge pilotée de l'e2e

- **Tâche** : M2-20 (1,5 DJ). Agents : `backend-dev`, `tester` (couverture et e2e), `devops` (deux variables de l'e2e). **Passage `privacy-officer` obligatoire** : effacement des noms, des commentaires et des personnes de référence.
- **Exigences** : C5, C6, N5, N7, N16, N17, ADR 0003 (points 5 à 8, pré-mortem 2 et 3), ADR 0004 (points 8 et 11 : la couture seulement).
- **Dépend de** : M2-15 (`publisher`, `audit_log`), M2-16 (`announcement`), M2-19 (`internal_notification`, purge S1). Le paquet `retention/` peut être écrit en parallèle de M2-18 et M2-19, sur les tables de M2-16.
- **Reprise de StageKamp** (ADR 0001) : le patron de `alert/AlertScheduling.kt` :
  - `SchedulingConfigurer` et `addFixedDelayTask`, avec un premier passage au démarrage ;
  - propriété d'intervalle et propriété `scheduling-enabled`, fausse dans les tests du backend, qui lancent les passages eux-mêmes ;
  - horloge injectée ;
  - verrou `pg_try_advisory_xact_lock` ;
  - diagnostic d'échec sans message (types, `SQLState`, contrainte, table, première ligne de notre code).
- **Points de revue repris** : S3 (la purge des signalements existe avant qu'un environnement soit joignable depuis Internet) ; S1 côté job ; couverture de 100 % avec des seuils Kover par paquet (M2-12).
- **Revue privacy du 2026-10-31** (`docs/legal/sprint-3-specs-annonces.md`) appliquée :
  - P3 : la ligne publisher purgée est supprimée 12 mois après sa purge (décision par défaut du lead, que le fondateur peut changer) ;
  - P4 : horloge pilotée impossible sur un hôte déployé ;
  - P11 : l'UUID d'un publisher dans un journal est un identifiant pseudonyme.

## 1. Périmètre

Un passage horaire, idempotent : un passage manqué est rattrapé par le suivant. Il fait, dans cet ordre :

| # | Étape | Règle | ADR 0003 |
| --- | --- | --- | --- |
| 1 | Fin du nom | `deceased_display` à `NULL` quand `name_expires_at` est atteint ; `consent_name` reste vrai, comme trace de l'accord. Commentaires des signalements de l'annonce effacés (S1) | points 4 et 6 |
| 2 | Expiration et purge | statut `EXPIRED`, colonnes de `announcement_purged_row` à `NULL`, `purged_at` posé, quand `expires_at` est atteint. Commentaires effacés (S1) | point 6 |
| 3 | Journal privé | ligne purgée supprimée **12 mois après la date de prière** ; ses signalements et notifications partent en cascade | points 6 et 7 |
| 4 | Signalements | commentaire effacé à `expires_at`, ou 30 jours après la décision pour une fiche ; ligne supprimée 12 mois après sa création | point 7, amendement du 2026-10-29 |
| 5 | Publishers | personne de référence et code effacés à la révocation (filet), à l'échéance de la vérification, quand le compte a été supprimé, ou 30 jours après un code jamais utilisé | point 7 |
| 5b | Publishers purgés | ligne pseudonyme supprimée **12 mois après `purged_at`** ; `announcement.publisher_id` passe à `NULL` | point 7 (P3) |
| 6 | Journal d'audit | lignes de plus de 12 mois supprimées | point 8 |
| 7 | Notifications internes | supprimées 90 jours après leur création | spec M2-18-M2-19, section 8 |

Le retrait, lui, purge tout de suite, dans sa propre transaction (M2-18, M2-19). Le job n'est qu'un filet pour ce cas.

## 2. Structure

- `retention/RetentionScheduling.kt` : patron de StageKamp.
  - `janaza.retention.pass-interval` (`JANAZA_RETENTION_PASS_INTERVAL`) : `PT1H` partout, e2e compris : l'e2e déclenche les passages par `PUT /api/v1/internal/test-clock`, qui lance un passage synchrone (décision du lead du 2026-11-02, spec M2-23 section 2) ;
  - `janaza.retention.scheduling-enabled` : faux dans les tests du backend ;
  - premier passage au démarrage, à l'enregistrement de la tâche.
- `retention/RetentionPass.kt` : `runPass(now: Instant)`. Il exécute dans l'ordre une liste de beans `RetentionStep` (`name`, `order`, `run(now): StepResult`). L'échec d'une étape est journalisé et n'empêche pas les suivantes.
- Les étapes 1 et 2 appellent `AnnouncementTransitions.endNamesDue(now)` et `expireDue(now)` (`announcement/lifecycle`), seul service qui écrit dans `announcement` (ADR 0003, point 5). Les autres étapes sont dans `retention/`.
- **Échéances calculées en Kotlin**, à partir de l'horloge injectée et en heure de Bruxelles, puis passées en paramètres :
  - `cutoff12Months = now.atZone(BRUSSELS).minusMonths(12).toInstant()` ;
  - `today12Months = now.atZone(BRUSSELS).toLocalDate().minusMonths(12)`.

  Aucune requête n'utilise `now()` ni l'arithmétique d'intervalle de la session, sauf la borne de l'étape 6 (section 3.6).
- **Verrou** : chaque transaction d'étape commence par `SELECT pg_try_advisory_xact_lock(:key)`, avec `AdvisoryLocks.RETENTION = 0x4A5A_7265_7465_6E74L` (« JZretent »). Si une autre instance tient le verrou, l'étape est sautée pour ce passage.
- **Lots** :
  - chaque étape traite des lots de 500 lignes (`… ORDER BY …, id LIMIT 500 FOR UPDATE SKIP LOCKED`), un lot par transaction, jusqu'à un lot incomplet ;
  - `SKIP LOCKED` évite d'attendre une ligne qu'une requête de l'API modifie : elle sera traitée au passage suivant ;
  - **une ligne en échec ne bloque pas les autres** (pré-mortem 3). Si un lot échoue, ses lignes sont reprises une par une, chacune dans sa transaction. Une ligne qui échoue encore est comptée et journalisée (section 4), puis sautée.

## 3. Requêtes

Toutes vérifiées le 2026-10-31 sur `postgis/postgis:18-3.6` après V1 à V11. Les CTE `audit` montrent les lignes écrites, telles que vérifiées ; dans le code, ces lignes sont écrites par `AuditLog.recordBatch` (M2-15, section 7) avec les identifiants renvoyés par `RETURNING`, dans la même transaction : aucun paquet n'écrit dans `audit_log` en dehors de ce composant. Scénario fictif : une annonce nommée « Fictif Exemple », prière le 2026-12-01, avec un signalement commenté. À `2026-12-02T23:00Z`, l'étape 1 efface le nom (1 nom, 1 commentaire, 1 audit). À `2026-12-07T23:00Z`, l'étape 2 passe l'annonce à `EXPIRED`, garde le type d'inhumation, la date, la prière et la mosquée. Avec `today = 2027-12-01`, l'étape 3 supprime la ligne, et plus aucun commentaire ne contient « Fictif ».

### 3.1 Étape 1 — fin du nom

```sql
WITH batch AS (
    SELECT id FROM announcement
    WHERE deceased_display IS NOT NULL AND name_expires_at <= :now
    ORDER BY name_expires_at, id LIMIT 500 FOR UPDATE SKIP LOCKED
), ended AS (
    UPDATE announcement a SET deceased_display = NULL FROM batch WHERE a.id = batch.id RETURNING a.id
), comments AS (
    UPDATE report r SET comment = NULL, purged_at = :now
    FROM ended WHERE r.announcement_id = ended.id AND r.purged_at IS NULL RETURNING r.id
), audit AS (
    INSERT INTO audit_log (occurred_at, actor_kind, action, target_kind, target_id, changed_fields)
    SELECT :now, 'SYSTEM', 'ANNOUNCEMENT_ANONYMISED', 'ANNOUNCEMENT', id, '{deceased_display}' FROM ended RETURNING id
)
SELECT (SELECT count(*) FROM ended) AS names_ended, (SELECT count(*) FROM comments) AS comments_purged;
```

- Aucun message aux téléphones : l'app applique la même échéance (ADR 0004, point 11). Aucun événement.
- Le commentaire d'un signalement est effacé dès que le nom disparaît (S1, lecture stricte de « passage à l'anonymat »).

### 3.2 Étape 2 — expiration et purge

```sql
WITH batch AS (
    SELECT id FROM announcement
    WHERE purged_at IS NULL AND expires_at <= :now
    ORDER BY expires_at, id LIMIT 500 FOR UPDATE SKIP LOCKED
), purged AS (
    UPDATE announcement a
    SET status = 'EXPIRED', deceased_display = NULL, gender = NULL, withdrawal_token_hash = NULL,
        burial_cemetery_key = NULL, repatriation_country = NULL, ceremony_language = NULL, estimated_time = NULL,
        purged_at = :now
    FROM batch WHERE a.id = batch.id AND a.status IN ('DRAFT', 'PUBLISHED')
    RETURNING a.id
), comments AS (
    UPDATE report r SET comment = NULL, purged_at = :now
    FROM purged WHERE r.announcement_id = purged.id AND r.purged_at IS NULL RETURNING r.id
), audit AS (
    INSERT INTO audit_log (occurred_at, actor_kind, action, target_kind, target_id, changed_fields)
    SELECT :now, 'SYSTEM', 'ANNOUNCEMENT_EXPIRED', 'ANNOUNCEMENT', id,
           '{status,deceased_display,gender,withdrawal_token_hash,burial_cemetery_key,repatriation_country,ceremony_language,estimated_time,purged_at}'
    FROM purged RETURNING id
)
SELECT (SELECT count(*) FROM purged) AS purged, (SELECT count(*) FROM comments) AS comments_purged;
```

Ce qui reste (journal privé, R21) : la date, la prière, la mosquée, l'organisation, le publisher, le type d'inhumation, le statut, les horodatages, l'identifiant court et la version du texte de consentement. Rien qui permette de reconnaître le défunt.

### 3.3 Étape 3 — journal privé

```sql
WITH batch AS (
    SELECT id FROM announcement
    WHERE purged_at IS NOT NULL AND prayer_date <= :today12Months
    ORDER BY prayer_date, id LIMIT 500 FOR UPDATE SKIP LOCKED
)
DELETE FROM announcement a USING batch WHERE a.id = batch.id RETURNING a.id;
```

Audit `ANNOUNCEMENT_DELETED` (acteur `SYSTEM`). Les signalements et les notifications de l'annonce partent en cascade (`ON DELETE CASCADE`). Une annonce non purgée n'est jamais supprimée : l'étape 2 passe avant.

### 3.4 Étape 4 — signalements (S3)

```sql
-- Comments: an announcement's at its expires_at (net for S1); a directory entry's at its expires_at (created_at + 90
-- days) or 30 days after the team's decision, whichever comes first (StageKamp e1-signalements.md, section 4.1).
UPDATE report SET comment = NULL, purged_at = :now
WHERE id IN (
    SELECT id FROM report
    WHERE purged_at IS NULL
      AND (expires_at <= :now OR (announcement_id IS NULL AND reviewed_at <= :cutoff30Days))
    ORDER BY id LIMIT 500 FOR UPDATE SKIP LOCKED);

DELETE FROM report
WHERE id IN (SELECT id FROM report WHERE created_at <= :cutoff12Months ORDER BY id LIMIT 500 FOR UPDATE SKIP LOCKED);
```

- `purged_at` est posé aussi sur un signalement sans commentaire : il dit que l'échéance est traitée.
- **Lecture de la décision du fondateur du 2026-10-29** (« supprimés 30 jours après la décision, et au plus tard 90 jours après leur création ») : c'est le commentaire, seule donnée personnelle, qui est effacé à ces échéances. La ligne pseudonyme (cible, type, statut, dates) est supprimée après 12 mois, comme le dit le tableau du point 7 de l'ADR 0003, et comme dans StageKamp.

### 3.5 Étape 5 — personnes de référence des publishers

```sql
UPDATE publisher
SET reference_name = NULL, reference_phone = NULL, invitation_code_hash = NULL, invitation_expires_at = NULL,
    purged_at = :now
WHERE id IN (
    SELECT id FROM publisher
    WHERE purged_at IS NULL AND (
        revoked_at IS NOT NULL                                                -- net: the revocation purges at once
        OR expires_at <= :now                                                 -- verification not renewed
        OR (account_id IS NULL AND invitation_code_hash IS NULL)              -- account deleted after the link
        OR (account_id IS NULL AND invitation_expires_at <= :cutoff30Days))   -- invitation never redeemed
    ORDER BY id LIMIT 500 FOR UPDATE SKIP LOCKED)
RETURNING id;
```

Audit `PUBLISHER_PURGED` (acteur `SYSTEM`) par ligne. La ligne reste, pseudonyme, 12 mois (étape 5b).

### 3.5b Étape 5b — lignes publisher purgées (P3)

```sql
DELETE FROM publisher
WHERE id IN (
    SELECT id FROM publisher
    WHERE purged_at IS NOT NULL AND purged_at <= :cutoff12Months
    ORDER BY id LIMIT 500 FOR UPDATE SKIP LOCKED)
RETURNING id;
```

- Audit `PUBLISHER_DELETED` (acteur `SYSTEM`) par ligne.
- `announcement.publisher_id` passe à `NULL` (`ON DELETE SET NULL`). Le déclencheur d'`announcement` l'autorise : après la publication, `publisher_id` ne peut que devenir `NULL` (M2-16, P7). Le journal privé se lit par `organization_id`.
- Les lignes d'audit de ce publisher ont alors plus de 12 mois et sont supprimées par l'étape 6.
- Vérifié le 2026-10-31 sur l'image : la suppression d'un publisher purgé depuis 13 mois, cité par une annonce vivante et par une annonce retirée et purgée, réussit. Les deux annonces restent, avec `publisher_id` à `NULL`.
- On perd au-delà de ces 12 mois l'historique « qui a vérifié ce publisher, et quand ». La fiche de l'organisation garde son `verified_at` et son `verified_by`.

### 3.6 Étape 6 — journal d'audit

```sql
DELETE FROM audit_log
WHERE id IN (
    SELECT id FROM audit_log
    WHERE occurred_at <= :cutoff12Months
      -- The append-only trigger refuses a row younger than 12 months by the database's clock: the same bound here, so
      -- that a driven clock (e2e) or a clock skew never makes the whole step fail. Equal clocks in production.
      AND occurred_at <= now() - interval '12 months'
    ORDER BY id LIMIT 1000);
```

Vérifié le 2026-10-31 : la même suppression bornée par la seule horloge de l'API, avancée d'un an, est refusée par le déclencheur (« audit_log rows are kept 12 months ») ; avec les deux bornes, elle passe.

### 3.7 Étape 7 — notifications internes

```sql
DELETE FROM internal_notification
WHERE id IN (SELECT id FROM internal_notification WHERE created_at <= :cutoff90Days ORDER BY id LIMIT 1000);
```

## 4. Journaux

- Une ligne `INFO` par passage : `retention.pass namesEnded=1 expired=2 privateLogDeleted=0 reportCommentsPurged=3 reportsDeleted=0 publishersPurged=0 auditDeleted=0 notificationsDeleted=0 skipped=0 durationMs=41`. Des nombres seulement.
- Échec d'une étape : `retention.step <name> failed: <diagnosis>` en `ERROR`, avec le diagnostic de StageKamp (types d'exception, `SQLState`, contrainte, table, première ligne de `be.mazipro.`), **jamais le message ni le DETAIL**.
- Ligne sautée après la reprise une par une : `retention.step <name> skipped row <uuid>: <diagnosis>`. L'UUID d'une annonce, d'un signalement ou d'un publisher est un **identifiant pseudonyme**, jamais un identifiant de compte (ADR 0004, point 9), utile à l'exploitation. Les journaux du conteneur sont gardés au plus N jours : M2-37 fixe N (la revue des ADR propose 7 jours) et l'inscrit au registre (ligne T8) (P11).
- Aucune valeur de colonne n'est journalisée, à aucun niveau.

## 5. Couverture (100 %)

- Variante Kover `rules` (M2-12) : ajouter `be.mazipro.janaza.retention`, en plus de `announcement.rules` et `announcement.lifecycle` (M2-16), avec 100 % en lignes et en branches.
- `RetentionScheduling` est exclue de la variante par son nom de classe : c'est du câblage, couvert par un test de contexte qui vérifie que la tâche est enregistrée quand `scheduling-enabled` est vrai, et absente sinon.
- Les tests d'intégration (Testcontainers) comptent dans la mesure. Les chemins d'échec (lot qui échoue, reprise une par une, ligne sautée, verrou pris par une autre instance) sont couverts par des tests, pas exclus.

## 6. Couture pour M2-32 (signaux aux téléphones et lignes `delivery`)

Rien de la diffusion n'existe dans ce sprint. Deux points d'entrée suffisent :
- **Retrait et anonymisation** : `AnnouncementEvent.Withdrawn` et `Anonymised`, publiés dans la transaction (M2-16, section 8). M2-32 les écoute après la validation pour envoyer le message silencieux (ADR 0004, point 8). Au retrait, il supprime les lignes `delivery` après cet envoi.
- **Expiration** : M2-32 ajoute un bean `RetentionStep` (ordre 25, entre l'expiration et le journal privé). Il garde les compteurs agrégés sur l'annonce, puis supprime les lignes `delivery` des annonces purgées (ADR 0003, point 6 ; ADR 0004, point 9).

M2-20 ne crée ni interface d'envoi, ni table, ni drapeau pour M2-32.

## 7. Fichier d'événements à rejouer après une restauration : en M2-38

Il est écrit en **M2-38**, pas maintenant :
- il ne sert qu'avec des sauvegardes de données réelles, qui commencent avec M2-38 (sprint 6), avant la bêta fermée du 22 mars. Aucune donnée réelle n'existe avant ;
- il demande un volume distinct de la base, une copie horaire vers le stockage des sauvegardes et une rotation sur 35 jours (ADR 0003, pré-mortem 2). Ce sont des réglages de M2-37 et M2-38 qui n'ont pas de sens sur la pile locale ;
- M2-38 teste la procédure de restauration de bout en bout. Le fichier y est éprouvé avec elle, pas isolément.

La couture existe déjà : les événements `Withdrawn` et `Anonymised` (M2-16, section 8). M2-38 ajoute un événement `PublisherRevoked` à la révocation (M2-15) et un écouteur qui écrit une ligne JSON par événement, avec les seuls UUID. **Charge** : environ 0,25 DJ à ajouter à M2-38 (1 DJ au calendrier).

Pour la sonde d'exploitation de M2-38 (pré-mortem 3), les deux requêtes à surveiller :

```sql
SELECT count(*) FROM announcement WHERE purged_at IS NULL AND expires_at < now() - interval '2 hours';
SELECT count(*) FROM announcement WHERE deceased_display IS NOT NULL AND name_expires_at < now() - interval '2 hours';
```

## 8. Horloge pilotée de l'e2e (partie backend)

StageKamp ne pilote pas l'horloge en e2e : ses tests calculent des dates relatives au présent. Janaza en a besoin pour la fin du nom, l'expiration, le journal de 12 mois (M2-23), puis pour les 2 minutes du repli email (M2-35, ADR 0004). Le mécanisme n'existe **que** dans l'environnement `e2e` :
- `TimeConfiguration` fournit une `OffsetClock` (horloge système UTC plus un décalage, tenu dans une `AtomicReference<Duration>`) quand `janaza.environment` vaut `e2e`, et `Clock.systemUTC()` sinon.
- `TestClockController` (`@Hidden`, créé seulement en `e2e`) :
  - `GET /api/v1/internal/test-clock` → `{ "now": "…", "offsetSeconds": 0 }` ;
  - `PUT /api/v1/internal/test-clock` avec `{ "offsetSeconds": 691200 }`. Le décalage va de 0 à 400 jours ; hors bornes : 400.
- Gardes :
  - route interne, donc jeton interne exigé (spec M2-18-M2-19, section 7.1) ;
  - bean absent hors `e2e` ;
  - l'environnement `e2e` exige un projet Firebase de test (spec M2-16-M2-17, section 3.1) : une configuration de production marquée `e2e` ne démarre pas ;
  - **P4** : l'environnement `e2e` exige aussi que `JANAZA_PUBLIC_BASE_URL` vise `localhost` ou `127.0.0.1` (même section). Une instance déployée sert une adresse publique en `https` : elle ne peut pas être `e2e`. L'horloge pilotée n'existe donc que sur un poste local ou en CI ;
  - un `WARN` au démarrage : « test clock enabled (e2e environment) ».
- Tout ce qui lit l'horloge injectée avance : validations, vues, job, limites de débit, et aussi la vérification des jetons Firebase (`exp`, `iat`). L'e2e signe donc ses jetons à l'heure pilotée (spec M2-23, section 2). Le cache des clés publiques expire et se recharge depuis le faux serveur de clés.
- L'horloge de la base ne bouge pas. Seul le déclencheur d'`audit_log` s'en sert, d'où la double borne de la section 3.6. Les tests e2e de l'étape 6 insèrent des lignes d'audit déjà anciennes, ce que le déclencheur permet.
- Un test du backend vérifie que le bean et la route n'existent pas sous `test` et `production`.

## 9. S3 : avant Internet

- Cette tâche met en place la purge des signalements (section 3.4). Aucun environnement n'est joignable depuis Internet avant M2-37.
- M2-37 garde dans sa définition de « fini » : `POST /api/v1/reports` n'est ouvert sur un environnement que si ce job y tourne.

## 10. Tests (tester vérifie)

**Backend** (`retention/`, Testcontainers, `MutableClock` ; noms `Fictif …`, commentaire `Fictif-Commentaire-Secret`) :
- `C5 N5 ends the name at name_expires_at` : à `name_expires_at` moins 1 seconde, rien ne change ; à `name_expires_at`, le nom est nul, `consent_name` reste vrai, commentaire purgé, une ligne d'audit. Pour une prière du 2027-03-26 (fin du nom la nuit du passage à l'heure d'été) et du 2027-10-29.
- `C5 expires and purges at expires_at` : bornes moins 1 seconde, égal, plus 1 heure. Prières du 2027-03-27 et du 2027-10-24. Toutes les colonnes de `announcement_purged_row` nulles ; `burial_kind`, `prayer_date`, `prayer`, `mosque_id` gardés ; statut `EXPIRED` depuis `PUBLISHED` et depuis `DRAFT` (ligne insérée en SQL).
- `C5 keeps the private log 12 months after the prayer date` : supprimée le jour où `today = prayer_date + 12 mois`, gardée la veille ; une annonce non purgée jamais supprimée ; ses signalements et notifications supprimés en cascade.
- Une annonce retirée (déjà purgée) n'est pas retouchée par l'étape 2.
- Signalements : fiche à 90 jours moins une minute, 90 jours, 90 jours plus une heure ; fiche décidée il y a 29 et 30 jours ; annonce à son `expires_at` ; suppression à 12 mois moins un jour et à 12 mois.
- Publishers : vérification échue ; compte supprimé (`DELETE FROM account`) ; code jamais utilisé, 29 puis 30 jours après son échéance ; ligne révoquée non purgée (filet).
- **Publishers purgés (P3)** : ligne supprimée à `purged_at` + 12 mois, gardée la veille ; une annonce qui la cite garde sa ligne, avec `publisher_id` à `NULL` ; une ligne d'audit `PUBLISHER_DELETED`.
- Audit : ligne insérée 13 mois avant l'horloge de la base supprimée ; ligne récente gardée, même avec une horloge de test avancée de 2 ans (l'étape n'échoue pas).
- Notifications : 90 jours.
- **Robustesse** : une ligne rendue impossible à purger (déclencheur de test ajouté dans le test, qui refuse une ligne précise) n'empêche pas les 600 autres d'un même passage d'être traitées ; le passage journalise `skipped row <uuid>` sans valeur. Une étape qui lève une exception n'empêche pas les suivantes.
- **Concurrence** : deux `runPass` en parallèle traitent chaque ligne une fois (comptes totaux justes, aucune erreur).
- **Idempotence** : un second passage au même instant ne change rien et n'écrit aucun audit.
- **Journaux** : au niveau `TRACE` racine, ni « Fictif » ni le marqueur de commentaire n'apparaissent dans les journaux d'un passage, réussi ou en échec.
- Horloge pilotée : `OffsetClock` (décalage, bornes, retour à 0) ; route absente hors `e2e`.
- Kover : la vérification `koverVerifyRules` passe à 100 % sur les trois paquets.

**e2e** : les scénarios avec l'horloge pilotée sont dans la spec M2-23 (section 3). devops ajoute à `infra/compose.e2e.yaml` : `JANAZA_ENVIRONMENT: e2e`.

## 11. Hors périmètre

- Suppression des comptes inactifs (12 mois, avertissement à 11 mois) et suppression chez Firebase : M2-31.
- **Pour M2-31 (P3)** : la suppression d'un compte purge la personne de référence de ses lignes publisher **dans la même transaction**. L'étape 5 du job reste le filet.
- Lignes `delivery` et signaux aux téléphones : M2-32 (section 6).
- Fichier de rejeu, sonde d'exploitation, procédure de restauration : M2-38 (section 7).
- Suppression des `checklist_share` (M3-06) et des `checklist_usage` (avec leur table) : leurs tâches ajouteront une étape.
