# ADR 0001 — Réutilisation du template StageKamp par copie et renommage

- **Statut** : acceptée (décision du 2026-10-28)
- **Date** : 2026-10-28
- **Exigences liées** : sections 8 et 13 du plan, N13, N15, N17

## Contexte

Un seul développeur porte StageKamp et Janaza BE. Le plan (sections 8 et 13) demande le même squelette technique pour les deux, les mêmes versions et les mêmes scripts, et que chaque amélioration du template remonte dans les deux projets.

StageKamp a déjà en place (2026-10-28) :
- un backend Spring Boot 4.1 avec les erreurs RFC 9457, la pagination par curseur, la vérification des jetons Firebase, les comptes, les appareils et l'envoi FCM ;
- l'infra locale Compose compatible Podman ;
- un harnais e2e Playwright avec un faux serveur de clés Firebase et un faux FCM ;
- trois workflows de CI.

Il n'a pas encore de mobile, d'admin ni de site.

Les deux produits n'ont pas le même cycle. La bêta StageKamp est le 18 janvier 2027, Janaza ouvre sa bêta le 22 mars. Leurs données n'ont pas la même sensibilité : des stages d'enfants d'un côté, des défunts et des données qui révèlent une religion de l'autre.

## Décision

1. **Copie puis renommage, sans bibliothèque partagée.** Les pièces de StageKamp sont copiées dans Janaza, puis renommées :
   - le package `be.mazipro.stagekamp` devient `be.mazipro.janaza` ;
   - le préfixe `stagekamp` devient `janaza` dans les noms de projet Compose, de base, de conteneur et de variables d'environnement.

   Chaque repo reste autonome : il compile, se teste et se déploie seul.
2. **Les améliorations remontent dans les deux repos.**
   - Une correction ou une amélioration d'une pièce reprise se fait dans le repo où le besoin apparaît.
   - Elle est ensuite portée dans l'autre repo, dans un commit qui cite le commit d'origine, par exemple `fix(fcm): … (port de StageKamp abc1234)`.
   - Les versions communes (`docs/VERSIONS.md`) montent ensemble, la même semaine.
   - Au début de chaque jalon, le lead compare les pièces reprises dans les deux repos et note les écarts voulus dans le CHANGELOG.
3. **Pièces reprises** (liste validée par le fondateur le 2026-10-28) :

   | Quoi | Origine dans StageKamp | Tâche Janaza |
   | --- | --- | --- |
   | Socle API : RFC 9457, pagination par curseur, OpenAPI, limites de taille et de débit | `backend/src/main/kotlin/be/mazipro/stagekamp/api/*` (`ApiExceptionHandler`, `CursorPagination`, `TokenBucket`, `RequestBodyLimitFilter`…) | M2-05 |
   | Vérification des jetons Firebase | `…/security/*` (ADR 0006 de StageKamp) | M2-05 |
   | Comptes et appareils | `…/account/Account*.kt`, `Device*.kt` | M2-15, M2-32 |
   | Envoi FCM et accusés de réception | `…/fcm/*` (ADR 0008 de StageKamp), `…/alert/AlertSender.kt`, `NotificationRepository.kt`, `V14__create_device_and_delivery.sql` | M2-32 |
   | Passage périodique sous verrou consultatif, horloge injectée | `…/alert/AlertScheduling.kt` (ADR 0007 de StageKamp) | M2-20 |
   | Signalements, limiteur de débit compris | `…/report/*`, `V8__create_report.sql`, `V9__harden_report.sql` | M2-14 |
   | Communes bruxelloises (codes REFNIS) et PostGIS | `V1__enable_postgis.sql`, `V2__create_commune.sql` | M2-09 |
   | Build, ktlint, detekt, Dockerfile, wrapper, JVM du daemon | `backend/build.gradle.kts`, `backend/config/detekt/`, `backend/gradle/` | M2-05 |
   | Infra locale et e2e | `infra/compose.yaml`, `infra/compose.e2e.yaml`, `infra/bootstrap.sh` | M2-06 |
   | Harnais e2e | `e2e/support/*`, `e2e/fcm/`, `e2e/firebase/`, `run-lock.ts` | M2-08 |
   | CI | `.github/workflows/backend.yml`, `e2e.yml` ; `data-guard.yml` devient la garde « aucun nom réaliste dans les fixtures » | M2-07 |
   | Outils d'IA | `.claude/settings.json`, `.graphifyignore`, `.claude/agents/*.md` | M2-02 |

   Ne sont **pas** repris : l'extraction (`extraction/*`, PDFBox, Jsoup, `extraction_run`), les stages et sessions, les fenêtres d'inscription, les périodes de congés et le planificateur d'alertes. Seul le patron du passage périodique est repris (ligne « Passage périodique » ci-dessus).
4. **Même VPS, mais conteneurs et base séparés** (section 8 du plan, N15) :
   - un projet Compose `janaza` distinct de celui de StageKamp, sans réseau commun ;
   - son propre conteneur PostGIS et son propre volume, avec un utilisateur et un mot de passe propres ;
   - ses propres sauvegardes, avec leur rétention et leur restauration ;
   - ses propres secrets, son propre projet Firebase (ADR 0007), son propre projet Sentry et son propre compte d'envoi Brevo ;
   - seul le reverse proxy du VPS est commun.

   Un déploiement ou une restauration de Janaza ne redémarre jamais StageKamp, et inversement.

## Alternatives considérées

- **Bibliothèque partagée** (module Gradle publié, ou dépôt commun en sous-module git) : une seule copie du code. En contrepartie, il faut publier et versionner la bibliothèque, et chaque changement doit être compatible avec les deux produits au même moment. Pour un développeur seul, avec deux calendriers de bêta décalés, ce couplage coûte plus que la double maintenance de quelques fichiers.
- **Un seul monorepo pour les deux produits** : il mélangerait deux politiques de données (défunts et religion d'un côté, enfants de l'autre), deux jeux de secrets et deux historiques. Une revue privacy de Janaza devrait aussi lire StageKamp.
- **Repartir de zéro** : contraire au plan (« ne réinvente rien »). Cela referait plusieurs tâches déjà livrées et testées dans StageKamp (M1-01 à M1-10).
- **Une seule base PostgreSQL, avec deux bases logiques** : plus économe en mémoire (un seul processus PostgreSQL). Mais les montées de version, les sauvegardes et les restaurations seraient couplées, et une fuite d'identifiants de l'instance toucherait les deux produits.

## Conséquences

- **Avantages** :
  - Janaza démarre avec un socle déjà testé, repris en 3 demi-journées (M2-05 à M2-08) ;
  - chaque repo reste simple à lire, à auditer et à déployer seul ;
  - les données de Janaza sont isolées de celles de StageKamp jusque dans la base et les sauvegardes.
- **Inconvénients** :
  - Le code repris existe en deux copies. Le report d'une correction dépend de la discipline du commit de port et de la comparaison en début de jalon. Un correctif de sécurité doit être porté le jour même.
  - Deux JVM et deux PostgreSQL tournent sur le même VPS. Le dimensionnement de la mémoire est à vérifier en M2-37, dans le budget de N15 (50 €/mois).
  - Les identifiants propres à StageKamp oubliés au renommage (nom de projet Firebase, préfixe de variable, nom de table) sont un risque. M2-05 cherche `stagekamp` dans tout le repo avant de clore la tâche.
