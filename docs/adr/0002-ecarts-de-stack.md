# ADR 0002 — Écarts de stack avec le plan : versions de StageKamp, minSdk 29, iOS sans Mac

- **Statut** : acceptée (décision du 2026-10-28)
- **Date** : 2026-10-28
- **Exigences liées** : section 8 du plan, N13, N15, N18, ADR 0001

## Contexte

La section 8 du plan fixe la stack : Spring Boot 3, PostgreSQL 16, Angular 18+, et un mobile Kotlin Multiplatform + Compose Multiplatform avec une cible iOS en M5. Elle demande aussi les mêmes versions que StageKamp « au moment du démarrage de M2 », pour partager les mises à jour.

Ces deux consignes se contredisent. StageKamp a déjà quitté les versions du plan (ADR 0001 de StageKamp, vérification du 2026-10-24). Une vérification a eu lieu le 2026-10-28 (`docs/VERSIONS.md`).

Deux autres écarts viennent de la réalité du projet :
- le template Android d'origine de ce dossier visait minSdk 24, alors que N18 exige Android 10 ;
- le poste de développement tourne sous Linux, sans Mac.

## Décision

Les versions de StageKamp priment sur celles écrites dans le plan.

| # | Plan | Retenu | Raison |
| --- | --- | --- | --- |
| 1 | Spring Boot 3 | **Spring Boot 4.1** (4.1.2) | La branche 3.5 n'est plus maintenue en open source depuis le 2026-06-30, et la 4.0 s'arrête le 2026-12-31. C'est la version de StageKamp. |
| 2 | Java (non précisé) | **Java 25 LTS** (Temurin) | LTS la plus récente, supportée par Spring Boot 4.1, déjà utilisée par StageKamp. |
| 3 | PostgreSQL 16 + PostGIS | **PostgreSQL 18 + PostGIS 3.6** (image `postgis/postgis:18-3.6`) | `uuidv7()` est natif, ce que demande la convention UUID v7. Support jusqu'en 2030. Même image que StageKamp, en production comme dans les tests. |
| 4 | Angular 18+ | **Angular 22** (22.2) | Version supportée la plus récente : support actif jusqu'au 2027-06-30, puis LTS jusqu'au 2028-06-30. Elle impose TypeScript 6.0, déjà la version de l'e2e. |
| 5 | minSdk 24 (template) | **minSdk 29**, compileSdk et targetSdk 37 | N18 exige Android 10 (API 29). API 37 = Android 17, la dernière version stable. |
| 6 | Cible iOS en M5 via Compose MP | **Inchangé, mais sans Mac** | Compiler et lancer une app iOS exige macOS et Xcode. Il faut un runner macOS ou un Mac **avant septembre 2027**. C'est non bloquant pour la V1, qui est Android seule. |

Compléments :
- **Kotlin** : 2.3 pour le backend (version alignée sur Spring Boot 4.1), 2.4 pour le mobile. Ce sont deux builds Gradle indépendants, comme dans StageKamp.
- **Module `shared`** : il n'aura que la cible Android jusqu'en M5. Son code reste du Kotlin commun : pas d'API Java dans `commonMain`. M3-01 évalue un garde-fou compilable sous Linux pour vérifier cette règle avant M5.

## Alternatives considérées

- **Suivre le plan à la lettre** (Spring Boot 3.5, PostgreSQL 16, Angular 18) : on démarrerait sur des versions hors support. Janaza ne pourrait plus partager les mises à jour de StageKamp, ce qui contredit la même section 8.
- **Garder minSdk 24** : on supporterait des appareils qu'aucune exigence ne demande. Il faudrait gérer des comportements plus anciens (notifications sans canaux avant Android 8, stockage d'avant Android 10) et tester sur de vieux appareils.
- **Acheter ou louer un Mac maintenant** : une dépense et du temps de configuration pour une cible qui n'arrive qu'en M5.
- **Abandonner iOS pour Flutter** : écarté par le plan, et contraire au socle commun avec StageKamp.

## Conséquences

- **Avantages** :
  - Janaza et StageKamp partagent les versions et les montées de version (`docs/VERSIONS.md`, ADR 0001) ;
  - toutes les briques sont dans leur fenêtre de support au lancement du 31 mai 2027.
- **Inconvénients** :
  - Le support open source de Spring Boot 4.1 s'arrête le 2027-07-31, deux mois après le lancement. Il faut planifier le passage à la 4.2 (en RC1 le 2026-10-28) dans les deux repos, au plus tard en juin 2027, hors période de bêta.
  - Spring Boot 4 est récent. Beaucoup d'exemples en ligne visent encore Boot 3 : Jackson 3 (`tools.jackson`), paquets de Testcontainers 2, modules de test séparés. Même remarque que dans StageKamp.
  - Angular 22 passe en LTS le 2027-06-30. La montée vers la version suivante se fera après le lancement.
  - Le module `shared` n'est compilé pour aucune cible iOS avant M5. Les surprises propres à iOS (bibliothèques sans cible iOS, API manquantes) ne se verront qu'à ce moment-là.
  - Le choix entre runner macOS et Mac, avec son coût, reste à trancher par le fondateur avant septembre 2027 (section 14 du plan).
