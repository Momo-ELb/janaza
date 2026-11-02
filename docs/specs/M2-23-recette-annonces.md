# M2-23 — Recette des annonces : revues privacy et tech-lead, e2e avec horloge pilotée, test canari

- **Tâche** : M2-23 (1,5 DJ). Agents : `tester` (e2e, 1 DJ), `privacy-officer` et `tech-lead` (revues, 0,5 DJ à eux deux), `devops` (motifs des journaux dans `e2e.yml`). C'est la **porte de la diffusion** : `ANNOUNCEMENT_BROADCAST_ENABLED` ne pourra passer à `true` (M2-32) que si cette recette est verte (`CLAUDE.md`, ADR 0004, point 1).
- **Exigences** : C1 à C6, E1, E3, N5, N9, N16, ADR 0003 (pré-mortem 1 : test canari ; pré-mortem 7 : horloge pilotée), ADR 0004 (point 1), ADR 0005 (point 3).
- **Dépend de** : M2-15 à M2-21 fusionnés sur `sprint-3`, avec la partie backend de l'horloge pilotée (spec M2-20, section 8).
- **Revue privacy du 2026-10-31** (`docs/legal/sprint-3-specs-annonces.md`) appliquée :
  - P1 : ligne du canari « UUID jamais dans le flux public » ;
  - P2 : motif `+3200` dans les journaux ;
  - P13 : conditions avant la première donnée réelle (section 7) ;
  - liste de la revue (section 5) complétée.
- **Reprise de StageKamp** : harnais Playwright, fixtures et nettoyage (`e2e/support/fixtures.ts`, `db.ts`), signature de jetons de test (`firebase.ts`), attente d'un passage périodique par sondage (`alerts-api.ts`, `ALERT_TIMEOUT_MS`). StageKamp ne pilote pas l'horloge : ses tests calculent des dates relatives au présent.

## 1. Pile de l'e2e

`infra/bootstrap.sh --e2e`, avec dans `infra/compose.e2e.yaml` (devops, M2-16 et M2-20) :
- `JANAZA_ENVIRONMENT: e2e` (horloge pilotée et garde des noms fictifs) ;
- `JANAZA_RETENTION_PASS_INTERVAL` laissé à `PT1H` : l'e2e déclenche les passages lui-même (section 2, décision du lead du 2026-11-02, revue tech-lead) ;
- `JANAZA_PUBLIC_BASE_URL: http://localhost:4321` ;
- `JANAZA_TEAM_CONTACT_EMAIL`, lu dans `infra/.env` (valeur fictive `equipe@janaza.invalid`, ajoutée par `bootstrap.sh`).

`JANAZA_INTERNAL_TOKEN` est généré dans `infra/.env` par `bootstrap.sh`. L'e2e le lit dans ce fichier.

## 2. Horloge pilotée, côté e2e

- `e2e/support/clock.ts` :
  - `setClockOffset(request, seconds)` et `resetClock(request)` appellent `PUT /api/v1/internal/test-clock` avec le jeton interne ;
  - `drivenNow()` renvoie l'heure pilotée (heure réelle plus le décalage connu de l'e2e).
- **Jetons à l'heure pilotée** : `signIdToken(uid, { now })` pose `iat`, `auth_time` et `exp` à partir de `drivenNow()`. Sinon le backend, dont l'horloge a avancé, refuserait le jeton comme expiré. Les fixtures `users` passent `drivenNow()` après chaque changement de décalage.
- **Isolation** : l'horloge est globale pour la pile. Les scénarios qui la déplacent sont dans un projet Playwright `time` :
  - il dépend de tous les autres (`dependencies`), donc tourne en dernier ;
  - `workers: 1`, `fullyParallel: false` ;
  - chaque fichier remet le décalage à 0 dans `afterAll` ;
  - le `globalSetup` le remet aussi à 0 au début de chaque exécution, au cas où un run a été interrompu.
- **Passage du job** : `PUT /api/v1/internal/test-clock` pose le décalage puis lance un passage du job de façon synchrone, et renvoie ses compteurs. Le même `PUT` sans changer le décalage déclenche un passage sans déplacer le temps. Aucun sondage ni attente : un passage en arrière-plan ne peut pas purger des lignes pendant les autres projets (décision du lead du 2026-11-02, sur la recommandation de la revue tech-lead).
- Les dates de prière sont calculées à partir de `drivenNow()` en heure de Bruxelles (`e2e/support/time.ts` de StageKamp, avec une date de départ).

## 3. Scénarios e2e (`e2e/tests/time/` et `e2e/tests/api/`)

Données : mosquée `E2E …` ; publisher confirmé (fixtures SQL : `test_announcement_at` et `trusted_at` posés) ; admin `e2e-admin-<run>` ; noms `Fictif <lettres aléatoires>`, sans chiffre (format du nom) ; téléphones de référence `+3200…` (P2).

Nettoyage (`e2e/support/db.ts`), dans cet ordre, car `announcement.organization_id` et `mosque_id` n'ont pas de cascade :
1. annonces des organisations `E2E %` (leurs signalements et notifications partent en cascade) ;
2. publishers de ces organisations ;
3. comptes `e2e-%` ;
4. organisations.

Les lignes d'`audit_log` de moins de 12 mois restent : le déclencheur les protège, et elles ne contiennent aucun nom.

| Id | Scénario | Attendu |
| --- | --- | --- |
| C2-anon | Publication sans `consentName` | `deceased_display` nul ; page interne : `deceasedName: null`, `gender` présent |
| C2-refus | Nom sans consentement | 400 sur `deceasedName`, la valeur absente de la réponse ; aucune ligne |
| C1-nom | Nom avec consentement, version `2026-10-28` | page : le nom ; flux public : ni nom ni identifiant court ; audit avec `deceased_display` dans les champs, sans valeur |
| R18 | PATCH `deceasedName` sur une annonce anonyme | 400 « cannot be added after publication » |
| E1-essai | Mode essai d'un publisher non confirmé | 200, `test_announcement_at` posé, `count(*)` d'`announcement` inchangé ; publication réelle → 403 |
| C6-masquage | Signalement `NAME_WITHOUT_CONSENT` par identifiant court | nom effacé tout de suite (page : `null`), `consent_name` faux ; deux notifications `NAME_MASKED` sans texte ; un second PATCH de nom → 400 |
| C6-proche | Aperçu du lien, puis retrait | aperçu sans nom et sans écriture ; retrait 204 ; page 410 ; ligne purgée ; notifications à l'équipe et à l'organisation ; lien rejoué → 404 |
| C6-équipe | Retrait et anonymisation par l'admin | purge, `withdrawn_by = TEAM`, notification à l'organisation |
| C5-nom (`time`) | Prière à J+1 (heure pilotée) ; décalage jusqu'à `nameVisibleUntil` + 1 minute | page : `deceasedName: null` avant même le passage du job ; puis `deceased_display` nul en base après le passage ; `consent_name` reste vrai ; commentaire d'un signalement de l'annonce effacé |
| C5-expiration (`time`) | Décalage jusqu'à `expiresAt` + 1 minute | page 404 ; ligne `EXPIRED` purgée ; journal privé : la ligne, sans nom, avec date, prière et mosquée |
| C5-report (`time`) | Report de 3 jours, puis décalage jusqu'à l'ancien `expiresAt` + 1 minute | page encore 200 (anonyme), échéances déplacées ; puis expiration au nouvel `expiresAt` |
| C5-journal (`time`) | Décalage jusqu'à date de prière + 12 mois + 1 jour | ligne supprimée ; signalements et notifications supprimés en cascade |
| E3-audit (`time`) | Ligne d'audit insérée en SQL 13 mois avant l'heure réelle | supprimée au passage suivant ; une ligne du scénario, récente, gardée |
| C3-off | Après toutes les publications | le faux FCM n'a reçu **aucun** message : la diffusion est coupée |

Les scénarios `time` reprennent leurs annonces à partir de l'heure pilotée. Ils ne dépendent pas des données des autres projets.

## 4. Test canari, limité aux canaux du sprint 3 (ADR 0003, pré-mortem 1)

`e2e/tests/time/canary.spec.ts`, dans le projet `time`.

**Nom** : `Fictif Zorbec <6 lettres aléatoires>`, unique par exécution, écrit dans un fichier de l'exécution pour l'étape des journaux.

**Déroulé** :
1. **A** : publiée avec le nom, orthographe corrigée (`Fictif Zorbek…` → `Fictif Zorbec…`), reportée d'un jour, puis l'horloge passe le lendemain de la prière.
2. **B** : publiée avec le nom, puis masquée par un signalement `NAME_WITHOUT_CONSENT`.
3. **C** : publiée avec le nom ; un signalement `WITHDRAWAL_REQUEST` dont le commentaire contient le nom canari et `E2E-COMMENT-<run>` ; puis retrait par le lien secret.
4. **D** : publiée avec le nom, et laissée expirer (horloge au-delà de `expiresAt`).

**Recherche du nom** (le test échoue au premier endroit interdit) :

| Canal | Règle |
| --- | --- |
| Réponses du flux public `GET /api/v1/announcements` (toutes les pages, à chaque étape) | **jamais** |
| **UUID des annonces A à D** (P1) | **jamais** dans le flux public : ni dans le corps, ni dans le curseur décodé en base64url (texte ou 16 octets) |
| Page interne, routes publisher et admin | seulement avant `name_expires_at` de l'annonce, et jamais pour B après le masquage, ni pour C après le retrait |
| Toutes les réponses après l'heure de fin du nom de A et de D | **jamais** (page, journal privé, admin, notifications) |
| `audit_log` (toute la table, en texte) | **jamais** |
| `report.comment` | aucune ligne ne contient `Zorbec` après le retrait de C (S1) |
| `internal_notification` (toute la table, en texte) | **jamais** (aucune colonne de texte, vérifié quand même) |
| Messages reçus par le faux FCM | **aucun message** (C3-off) |
| Journaux de **tous** les conteneurs de la pile (`backend`, `db`, `firebase-keys`, `fcm`) | **jamais** : devops ajoute `Zorbec` et `+3200` (téléphones de référence, P2) aux motifs de l'étape « No token, UID, e-mail or deceased name in the backend logs » d'`e2e.yml`, et étend l'étape à tous les services (elle couvre déjà `Fictif` et `E2E-COMMENT-`) |

**Hors du canari de ce sprint**, ajoutés à leur arrivée (règle du pré-mortem 1 : « puis à chaque nouveau canal ») : `<head>` et en-têtes de la page Astro (M2-29), `.ics` (M2-29, M3-11), messages FCM avec contenu (M2-32), emails du faux Brevo (M2-33), événements du faux Sentry (M2-38).

## 5. Revue `privacy-officer` (écrite dans `docs/legal/m2-23-annonces.md`)

À vérifier dans le code et les tests, pas seulement dans les specs :
1. **Nom** : aucune route publique ne le renvoie. Il ne sort que par la page interne, les routes publisher et admin, jusqu'à `name_expires_at`, par un seul composant (`AnnouncementViews`).
2. **Consentement** : case décochée par défaut côté API (`consentName` faux) ; version enregistrée ; nom refusé sans case ; aucun ajout de nom après la publication (déclencheur) ; masquage définitif.
3. **Rétention** : chaque ligne du tableau du point 7 de l'ADR 0003 qui existe dans ce sprint a son mécanisme et ses tests aux bornes (nom, colonnes purgées, journal privé, signalements, personne de référence, audit, notifications).
4. **S1, S3, S4, S10** fermés, preuves à l'appui.
5. **Journaux** : aucun nom, commentaire, jeton de retrait, code d'invitation, jeton interne, UID ni email, y compris au niveau `TRACE` racine et sur les erreurs (500 sans détail, diagnostic du job sans message).
6. **Mode essai** : aucune écriture d'annonce ; nom fictif imposé.
7. **Code d'invitation et lien de retrait** : seules les empreintes sont stockées ; affichés une fois ; jamais journalisés.
8. **Garde hors production** : présente en `local`, `test` et `e2e`, absente en `production`.
9. Consentement de l'article 9 : décision de la spec M2-15 (section 2.2) acceptée ou amendée.
10. Registre des traitements (brouillon) : annonces, publishers, signalements d'annonce, journal d'audit, notifications internes.
11. Constats de `docs/legal/sprint-3-specs-annonces.md` :
    - **P1** : aucune route sans compte ne renvoie l'UUID d'une annonce ni son heure de création ; curseur public chiffré ;
    - **P2** : `toString()` masqués et tests `TRACE` ;
    - **P3** : `verification_kind` et `verification_number`, et suppression des lignes publisher purgées ;
    - **P4** : environnement lié au projet Firebase exact et à l'adresse publique ;
    - **P5** : filtre interne sur la même constante que la règle `permitAll`, variantes de chemin testées ;
    - **P6** : portée par `organization_id` ;
    - **P7** : preuve du consentement immuable ;
    - **P8** : liste fermée des actions ;
    - **P9** : seau « annonce » réservé aux annonces vivantes ;
    - **P11** : formulation du journal du job.

## 6. Revue `tech-lead`

1. Une seule classe écrit dans `announcement` (`AnnouncementTransitions`) ; une seule écrit dans `audit_log` ; une seule construit les réponses d'annonce.
2. Aucune requête du flux d'annonce n'utilise `now()` de la base, sauf la borne documentée de l'étape 6 du job.
3. Refus par défaut : liste publique exacte, test paramétré des routes, aucune route d'écriture publique hors `POST /api/v1/reports`.
4. Kover vert à 100 % sur `announcement.rules`, `announcement.lifecycle`, `retention` et `content.rules`.
5. Migrations V8 à V11 : relues contre les specs ; les tests de table reprennent les cas vérifiés sur l'image.
6. OpenAPI : chaque nouvelle opération documente ses erreurs en `application/problem+json`, et ses exigences de sécurité (`bearerAuth`, `internalToken`) ; `@Hidden` sur l'horloge de test.
7. Aucune dépendance ajoutée sans entrée dans `docs/VERSIONS.md`.
8. Les points de revue du sprint 3 sont fermés dans le tableau des milestones (le lead met à jour).

## 7. Conditions avant la première donnée réelle (P13)

Elles ne bloquent pas la sortie de M2-23. Elles bloquent la première personne réelle, la première annonce réelle et l'ouverture de la bêta. Le lead les reporte dans le tableau des points de revue des milestones.

| Condition | Tâche qui la remplit | Vérifiée par |
| --- | --- | --- |
| **Aucune personne réelle ne se connecte avant `DELETE /me`** (suppression du compte et suppression chez Firebase). La démonstration du portail aux mosquées (sprint 4) se fait sur la pile locale, avec des comptes fictifs. Décision par défaut du lead, que le fondateur peut changer | M2-31 | M2-39 |
| **Pas de case de consentement de l'article 9 dans le portail** jusqu'à l'avis de l'avocat (question A de la revue). Les comptes de tous les environnements restent fictifs d'ici là. La notice d'information du portail est affichée avant la saisie du code d'invitation. Décision par défaut du lead | M2-24, L-01 | privacy-officer |
| **Comptes sans rôle ni consentement** : consentement enregistré dans la requête qui crée un compte d'abonné, ou suppression après 24 heures | M2-31 | tests de M2-31 |
| **Texte de la case de consentement au nom validé** (L-01), avec une nouvelle version avant la première annonce réelle. `"2026-10-28"` reste la version provisoire | L-01, puis la tâche qui change `ConsentText.CURRENT_VERSION` | privacy-officer |
| **N9 (retrait traité en moins d'une heure en journée)** : un signalement `WITHDRAWAL_REQUEST` alerte l'équipe, par les emails de M2-33 lus dans `internal_notification`, ou par une vérification manuelle planifiée | M2-33, ou consigne d'exploitation | M2-39 |
| **Sonde de M2-38** : elle alerte aussi quand la ligne `retention.pass` compte `skipped > 0` | M2-38 | devops |
| **Journaux du conteneur gardés N jours au plus** (N fixé en M2-37, 7 jours proposés), inscrits au registre (T8) | M2-37 | privacy-officer |
| **Vérification du déploiement dans les deux sens** (contrainte des noms fictifs absente en production, présente en staging), procédure pour la retirer, port du backend non publié, variantes de `/api/v1/internal` refusées au proxy, rotation de `JANAZA_INTERNAL_TOKEN` | M2-37 | M2-39 |

## 8. Critère de sortie

- Tous les scénarios de la section 3 et le canari sont verts **deux fois de suite** sur la pile e2e locale, et une fois en CI (`e2e.yml`).
- Les revues des sections 5 et 6 sont écrites, et leurs constats bloquants corrigés.
- Le lead note dans `docs/milestones/M0-M3.md` que la diffusion peut être activée en M2-32. Le drapeau reste `false` par défaut dans tous les fichiers de configuration jusqu'à la fin de M2-35.

## 9. Hors périmètre

- e2e navigateur (page Astro, publication chronométrée) : M2-30.
- Diffusion, accusés de réception, repli email, heures silencieuses : M2-35.
- Restauration d'une sauvegarde et rejeu des événements : M2-38.
