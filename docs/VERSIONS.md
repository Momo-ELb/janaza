# Versions figées

Vérifiées le 2026-10-28 (tâche M2-03). Point de départ : `docs/VERSIONS.md` de StageKamp, vérifié le 2026-10-24. Sources consultées le 2026-10-28 :
- Maven Central et dépôt Maven de Google : métadonnées des artefacts, et date de publication lue sur le POM de chaque version ;
- registre npm (`dist-tags` et dates de publication) ;
- versions GitHub des projets (Kotlin, Compose Multiplatform, MapLibre Compose, Roborazzi, Kover, actions GitHub) ;
- index des versions de Node.js (`nodejs.org/dist/index.json`), Docker Hub, API Adoptium, `services.gradle.org`, portail des plugins Gradle ;
- endoflife.date (Spring Boot, PostgreSQL, Angular, Node.js) et developer.android.com (Android 17).

Règles :
- **Même socle que StageKamp** (section 8 du plan, ADR 0001) : le backend, la CI et les tests de bout en bout gardent exactement les versions de StageKamp. Une mise à jour se fait dans les deux repos, la même semaine.
- **Correctifs** (patch) : à appliquer librement, dans les deux repos.
- **Version mineure ou majeure** : la noter ici, et rédiger un ADR si l'impact est structurant.
- **Délai de deux semaines** : une version publiée depuis moins de 14 jours attend, sauf correctif de sécurité. C'est déjà la pratique de StageKamp.
- **Revérification** : au début de chaque jalon, et avant d'ajouter une dépendance.

Colonne « État » :
- **en place** : la version est déjà dans le repo Janaza ;
- **à figer lors du scaffolding (tâche)** : la version est choisie ici, et la tâche indiquée l'écrit dans les fichiers de build. Pour le backend, la CI et l'e2e, c'est la version de StageKamp, recopiée telle quelle.

## Backend (`/backend`), repris de StageKamp

| Composant | Version | Où | État | Remarque |
| --- | --- | --- | --- | --- |
| JDK | 25 LTS (Temurin 25.0.5) | toolchain Gradle `25`, images `eclipse-temurin:25-jdk` et `25-jre` | à figer lors du scaffolding (M2-05) | Dernière version GA de la 25 selon l'API Adoptium (25.0.5+8). |
| Gradle | 9.8.2 | `backend/gradle/wrapper` | à figer lors du scaffolding (M2-05) | Dernière stable (2026-10-19). |
| Kotlin | 2.3.21 | `backend/build.gradle.kts` | à figer lors du scaffolding (M2-05) | Version que Spring Initializr associe à Spring Boot 4.1. Aucun correctif 2.3 plus récent sur Maven Central. Le mobile prend la 2.4 (voir plus bas). |
| Spring Boot | 4.1.2 | `backend/build.gradle.kts` | à figer lors du scaffolding (M2-05) | Publiée le 2026-10-22, dernière 4.1. Support open source de la 4.1 jusqu'au 2027-07-31 ; 4.0 jusqu'au 2026-12-31 ; 4.2 en RC1 (ADR 0002). |
| Plugin Spring dependency-management | 1.1.7 | `backend/build.gradle.kts` | à figer lors du scaffolding (M2-05) | Inchangé depuis 2024-12. |
| Flyway, Hibernate, Jackson 3, Testcontainers 2, driver PostgreSQL | gérés par Spring Boot 4.1.2 | | à figer lors du scaffolding (M2-05) | Ne pas fixer leurs versions à la main. |
| springdoc-openapi (webmvc-ui) | 3.2.0 | `backend/build.gradle.kts` | à figer lors du scaffolding (M2-05) | Publiée le 2026-10-24, pas encore de 3.2.1. Même remarque que StageKamp : Jackson 2 (introspection) à côté de Jackson 3, deux piles à surveiller pour les CVE. |
| networknt `json-schema-validator` (`com.networknt:json-schema-validator`) | 3.0.6 | `backend/build.gradle.kts` | en place (M2-11) | **Nouveau par rapport à StageKamp** : validation du contenu par les schémas JSON 2020-12 (`validateContent`, import de M2-12). Source : Maven Central, vérifiée le 2026-10-29 par `backend-dev`. Dernière version construite sur Jackson 3.1, la ligne que gère Spring Boot 4.1.2 : à remonter avec Jackson. |
| `snakeyaml-engine` (`org.snakeyaml:snakeyaml-engine`) | 3.0.1 | `backend/build.gradle.kts` | en place (M2-11) | **Nouveau par rapport à StageKamp** : analyseur YAML 1.2 du contenu, dont les événements montrent les ancres, alias et balises refusés par la règle `yaml` (spec M2-11). Source : Maven Central, vérifiée le 2026-10-29 par `backend-dev`. |
| PostgreSQL | 18 (18.6) | image `docker.io/postgis/postgis:18-3.6` (Compose et tests) | à figer lors du scaffolding (M2-05, M2-06) | `uuidv7()` natif. 18.6 est la dernière version mineure (2026-08-11). Le tag `18-3.6` a été reconstruit le 2026-10-26. |
| PostGIS | 3.6 | même image | à figer lors du scaffolding (M2-05, M2-06) | Zones d'abonnement et recherche des cimetières (ADR 0003, ADR 0004). |
| JVM du daemon Gradle | Temurin 25 | `backend/gradle/gradle-daemon-jvm.properties` | à figer lors du scaffolding (M2-05) | Même JVM en local et en CI. |
| ktlint | 1.8.0 (plugin Gradle `org.jlleitschuh.gradle.ktlint` 14.2.0) | `backend/build.gradle.kts` | à figer lors du scaffolding (M2-05) | Style `ktlint_official`. Dernières versions des deux. |
| detekt | 2.0.0-alpha.6 (plugin `dev.detekt`) | `backend/build.gradle.kts`, `backend/config/detekt/detekt.yml` | à figer lors du scaffolding (M2-05) | **Alpha assumée**, comme StageKamp : la 1.23.8 ne tourne pas sur Java 25. Toujours pas de 2.0 stable le 2026-10-28. |
| Kover | 0.9.11 | `backend/build.gradle.kts` | en place (M2-12) | **Nouveau par rapport à StageKamp** : couverture de 100 % exigée sur l'expiration, l'anonymisation et la sélection des checklists. Publiée le 2026-09-29 (GitHub `Kotlin/kotlinx-kover`, Maven Central). Le portail des plugins Gradle s'arrête à 0.9.9 le 2026-10-28 : déclarer `mavenCentral()` dans `pluginManagement`, ou prendre 0.9.9. À remonter dans StageKamp s'il l'adopte. |

Non repris de StageKamp : Apache PDFBox et Jsoup (pas de pipeline d'extraction dans Janaza).

## Tests de bout en bout (`/e2e`), repris de StageKamp

| Composant | Version | État | Remarque |
| --- | --- | --- | --- |
| Node.js | 24 LTS | à figer lors du scaffolding (M2-08) | `actions/setup-node@v7` en CI. Dernière 24 : 24.22.2 (2026-10-27). |
| `@playwright/test` | 1.64.1 | à figer lors du scaffolding (M2-08) | Dernière stable (2026-10-14). Navigateur Chromium. |
| TypeScript | 6.0.3 | à figer lors du scaffolding (M2-08) | Dernière 6.0. La 7.0.2 existe, mais `typescript-eslint` 8.72.1 exige `< 6.1.0` et Angular 22 exige `>= 6.0 < 6.1`. Une seule version de TypeScript dans tout le repo. |
| `pg`, `@types/pg` | 8.23.1 | à figer lors du scaffolding (M2-08) | Données de test injectées dans la base de la stack. |
| `eslint` / `@eslint/js` / `typescript-eslint` / `eslint-plugin-playwright` | 10.13.0 / 10.0.1 / 8.72.0 / 2.12.1 | à figer lors du scaffolding (M2-08) | `typescript-eslint` 8.72.1 est sorti le 2026-10-26 : à prendre dans les deux repos à partir du 2026-11-09. |
| `prettier` | 3.9.10 | à figer lors du scaffolding (M2-08) | |
| `ajv` / `ajv-formats` | 8.20.0 / 3.0.1 | à figer lors du scaffolding (M2-08) | Test de contrat contre OpenAPI. |
| `jose` | 6.2.13 | à figer lors du scaffolding (M2-08) | Signature des jetons Firebase de test. |
| `@types/node` | 24.19.2 | à figer lors du scaffolding (M2-08) | Dernière 24.x (2026-10-09). |
| nginx (serveur de clés de test) | `docker.io/library/nginx:1.30.6-alpine-slim` | à figer lors du scaffolding (M2-08) | Dernier correctif de la branche stable 1.30. |
| Node.js (faux FCM) | `docker.io/library/node:24.21.0-alpine` | à figer lors du scaffolding (M2-08) | Même image que StageKamp. `24.22.0-alpine` a deux semaines le 2026-10-28 et `24.22.1-alpine` date du 2026-10-22 : à passer ensemble dans les deux repos après le 2026-11-05. |

## CI (`.github/workflows/`)

| Action | Version | État | Remarque |
| --- | --- | --- | --- |
| `actions/checkout` | v7 | en place (M2-07) | Dernière : v7.0.1. |
| `actions/setup-java` | v6 (Temurin 25) | en place (M2-07) | Dernière : v6.1.0. |
| `gradle/actions/setup-gradle` | v6 | en place (M2-07) | Dernière : v6.4.1 (2026-10-28). |
| `actions/upload-artifact` | v7 | en place (M2-07) | Dernière : v7.0.2. |
| `actions/setup-node` | v7 (Node 24) | en place (M2-07) | Dernière : v7.1.0. |

Les actions sont épinglées par SHA de commit complet, avec la version en commentaire (revue `tech-lead` du sprint 1, commit `617253a`), et `persist-credentials: false`. StageKamp les épingle encore par version majeure.

Le contrôle des auteurs des textes AR et TR (`infra/ci/check-ar-tr-authors.sh`, `content.yml`) lit le YAML avec ce que fournit le runner `ubuntu-latest`, sans version figée : PyYAML (paquet système) ou, à défaut, yq v4 (mikefarah, préinstallé). Son autotest tourne avant chaque contrôle, avec chaque analyseur présent. Vérifié le 2026-10-29 avec PyYAML 6.0.3 (Fedora 44) et yq v4.54.1 (image `docker.io/mikefarah/yq:4`).

## Mobile (`/mobile`)

StageKamp n'a pas encore de module mobile : ces versions sont choisies ici, et StageKamp reprendra les mêmes à son M2-01.

Figées le 2026-10-29 (M3-01, M3-02) dans `mobile/gradle/libs.versions.toml`, après une nouvelle lecture de Maven Central et du dépôt Maven de Google (date de publication lue sur le POM). Le scaffolding a eu lieu le 2026-10-29, et non du 16 au 27 novembre comme prévu : la règle des deux semaines a donc écarté AGP 9.5.0 et Roborazzi 1.77.0.

| Composant | Version figée | Source | État | Remarque |
| --- | --- | --- | --- | --- |
| Kotlin | 2.4.21 | GitHub `JetBrains/kotlin` (2026-10-08), Maven Central | en place (M3-01) | 2.5.0 en bêta. Le backend reste en 2.3.21 : builds Gradle indépendants (ADR 0001 de StageKamp). Plugin du compilateur Compose à la même version. |
| Compose Multiplatform | 1.12.2 | GitHub `JetBrains/compose-multiplatform`, Maven Central (POM du 2026-10-15) | en place (M3-01) | Deux semaines pile le 2026-10-29. Sur Android, `org.jetbrains.compose.ui` 1.12.2 tire `androidx.compose.ui` 1.12.1 (POM vérifié). 1.13.0 en bêta. |
| Material 3 (Compose Multiplatform) | 1.9.0 (`org.jetbrains.compose.material3:material3`) | Maven Central | en place (M3-01) | Le plugin CMP ne fournit plus d'alias `compose.material3`, et Material 3 a sa propre numérotation : 1.9.0 est la dernière stable (1.10 à 1.13 en alpha ou bêta). Sur Android, elle tire `androidx.compose.material3` 1.4.0 (la 1.5 est en bêta). |
| Icônes Material | 1.7.3 (`org.jetbrains.compose.material:material-icons-core`) | Maven Central | en place (M3-01) | Dernière version publiée ; le jeu de base suffit et contient `Icons.AutoMirrored` (RTL, ADR 0008). Pas d'`icons-extended`. |
| Android Gradle Plugin | 9.4.1 | dépôt Maven de Google (POM du 2026-09-18) | en place (M3-01) | 9.5.0 (POM du 2026-10-28) attend jusqu'au 2026-11-11. Plugins `com.android.application` et `com.android.kotlin.multiplatform.library`, Kotlin intégré à AGP (pas de plugin `kotlin-android`). Build vérifié avec Kotlin 2.4.21, CMP 1.12.2 et compileSdk 37. |
| Gradle (mobile) | 9.8.2 | `services.gradle.org` | en place (M3-01) | Même version et même JVM de daemon (Temurin 25) que le backend, wrapper séparé dans `mobile/gradle/`. |
| compileSdk / targetSdk | 37 | developer.android.com (Android 17, stable depuis juin 2026) | en place (M3-01) | La date à laquelle Google Play exigera l'API 37 n'a pas été confirmée sur une source officielle. |
| minSdk | 29 | N18 (Android 10) | en place (M3-01) | ADR 0002. Le template Android d'origine était à 24. |
| Koin | 4.2.2 (BoM `io.insert-koin:koin-bom`) | Maven Central (2026-06-15) | en place (M3-01) | `koin-core`, `koin-android`, `koin-compose-viewmodel`, `koin-test`. |
| Ktor client | 3.6.0 | Maven Central (2026-09-16) | en place (M3-01) | Moteur OkHttp (tire OkHttp 5.5.0, qui déclare la permission INTERNET : retirée du manifeste tant qu'aucun appel n'existe). `ktor-client-mock` pour les tests. |
| SQLDelight | 2.4.1 | Maven Central (2026-10-06) | en place (M3-01) | Cache hors ligne (N4). `android-driver` dans l'app, `sqlite-driver` (JDBC) pour les tests sur la JVM. |
| kotlinx-coroutines | 1.11.0 | Maven Central (2026-05-07) | en place (M3-01) | |
| Cycle de vie KMP (ViewModel) | 2.11.0 (`org.jetbrains.androidx.lifecycle`) | Maven Central (2026-07-13) | en place (M3-01) | `lifecycle-viewmodel` et `lifecycle-viewmodel-compose`. |
| AndroidX Activity Compose | 1.13.0 | dépôt Maven de Google (2026-03-11) | en place (M3-01) | |
| MapLibre pour Compose | 0.20.0 (`org.maplibre.compose:maplibre-compose`) | GitHub `maplibre/maplibre-compose` (2026-10-10), Maven Central | à figer lors du scaffolding (M3-07) | **Avant la 1.0** : l'API peut changer d'une version mineure à l'autre. Les anciennes coordonnées `dev.sargunv.maplibre-compose` s'arrêtent à 0.10.4 (2025-07) : ne pas les utiliser. La source des tuiles est choisie en M3-07. |
| Tests de capture d'écran | Roborazzi 1.76.0 | GitHub `takahirom/roborazzi`, Maven Central (POM du 2026-09-29) | en place (M3-02) | 1.77.0 (POM du 2026-10-22) attend jusqu'au 2026-11-05. Images de référence dans `mobile/androidApp/screenshots/` ; `roborazzi.test.verify=true` fait échouer le build sur une différence. Écartés : Compose Preview Screenshot Testing de Google (0.0.1-alpha16, encore en alpha) et Paparazzi (1.3.5 de 2024-11, 2.0 en alpha). |
| Robolectric | 4.17 | Maven Central (2026-09-10) | en place (M3-02) | Accepte les qualificatifs `ar-rXB` et `en-rXA` et `@Config(fontScale = …)`, et fournit Android 17. Les tests tournent pourtant en **API 36** (`robolectric.properties`) : Espresso, tiré par les tests Compose (3.5.1, et encore 3.7.0), appelle `InputManager.getInstance()`, supprimée dans Android 17. Sur JDK 25, la JVM des tests reçoit `--add-exports=java.base/jdk.internal.access=ALL-UNNAMED`. Résultats du spike : `docs/specs/M3-02-spike-rtl.md`. |
| Espresso core (tests) | 3.5.1 | dépôt Maven de Google | en place (2026-10-30) | Déclaré explicitement pour régler le délai d'inactivité des tests Compose sous Robolectric (`createRobolectricComposeRule()`, 5 minutes) : c'est la version déjà tirée par les tests Compose, rien ne se résout autrement. Voir la section 9 de `docs/specs/M3-02-spike-rtl.md`. |
| Tests Compose sur la JVM | `androidx.compose.ui:ui-test-junit4` et `ui-test-manifest` 1.12.1 | dépôt Maven de Google (2026-09-09) | en place (M3-01) | Même version que l'UI Compose tirée par CMP 1.12.2. Règles `junit4.v2` (les anciennes sont dépréciées en 1.12). JUnit 4.13.2. |
| SnakeYAML (tests) | 2.7 | Maven Central (2026-08-30) | en place (M3-01) | Lecture de `translations.yaml` par `TranslationStatusTest` (ADR 0008, point 4). |
| ktlint / detekt | 1.8.0 (plugin 14.2.0) / 2.0.0-alpha.6 | comme le backend | en place (M3-01) | Mêmes versions et même base de règles que `backend/`. Exceptions mobiles : nommage des fonctions `@Composable`, source set `androidHostTest`. |
| Kover | 0.9.11 | GitHub `Kotlin/kotlinx-kover` (2026-09-29) | à figer avec la sélection des checklists (M3-04) | Pas ajouté en M3-01 : il n'y a encore aucune règle à couvrir à 100 %, et sa prise en charge des tests `androidHostTest` du plugin `com.android.kotlin.multiplatform.library` reste à vérifier. Même remarque que pour le backend sur le portail des plugins Gradle. |
| Firebase Android BoM | 35.1.0 | dépôt Maven de Google (2026-10-21) | à figer lors du scaffolding (M3-09) | Auth et Messaging seulement, sans Analytics ni Crashlytics (ADR 0007). |

## Web (`/web-admin`, `/web-public`)

| Module | Composant | Dernière stable au 2026-10-28 | Source | État | Remarque |
| --- | --- | --- | --- | --- | --- |
| `/web-admin` | Angular | 22.2.x (`@angular/core` 22.2.3 du 2026-10-14, `@angular/cli` 22.2.5 du 2026-10-28) | npm, endoflife.date | à figer lors du scaffolding (M2-24) | Support actif jusqu'au 2027-06-30, puis LTS jusqu'au 2028-06-30. Exige TypeScript `>= 6.0 < 6.1` : même 6.0.3 que l'e2e. |
| `/web-admin`, `/web-public` | Node.js | 24 LTS (24.22.2 du 2026-10-27) | nodejs.org, endoflife.date | à figer lors du scaffolding (M2-24) | Angular 22 demande `^24.15.0` ; Astro 7 demande `>= 22.23.4`. La 26 est devenue LTS le 2026-10-28 : passage à décider avec StageKamp. |
| `/web-admin` | SDK JavaScript Firebase | 13.1.0 (2026-10-21) | npm | à figer lors du scaffolding (M2-24) | Auth seulement : connexion par lien email (publishers) et Google (équipe), ADR 0007. |
| `/web-admin`, `/web-public` | stylelint + `stylelint-use-logical` | 17.16.0 (2026-10-01) + 2.1.3 (2026-02-04, compatible stylelint `< 18`) | npm | à figer lors du scaffolding (M2-24) | Propriétés CSS logiques uniquement, pour le RTL (ADR 0008). |
| `/web-public` | Astro | 7.4.x (7.4.3 du 2026-10-28, 7.4.2 du 2026-10-21) | npm | à figer lors du scaffolding (M2-29) | Rendu statique par défaut, et rendu serveur à la demande pour la page d'annonce (ADR 0005). M2-29 commence mi-décembre : prendre la dernière 7.4 ou 7.5 publiée depuis au moins deux semaines. |
| `/web-public` | `@astrojs/node` | 11.1.9 (2026-10-19) | npm | à figer lors du scaffolding (M2-29) | Mode `standalone`, dans son propre conteneur sur le VPS. Dépendance pair `astro ^7.2.1`. |

## Services sans SDK

| Service | Accès | Remarque |
| --- | --- | --- |
| FCM | API HTTP v1 appelée par le `RestClient` de Spring, jeton OAuth 2.0 signé avec Nimbus | Code de StageKamp (ADR 0008 de StageKamp, ADR 0004). Pas de SDK Firebase Admin. |
| Brevo | API transactionnelle v3 appelée par le `RestClient` de Spring | ADR 0004. Pas de SDK. |
| Firebase Auth (backend) | Vérification des jetons avec les clés publiques X.509 de Google | Code de StageKamp (ADR 0006 de StageKamp). |

## Outils d'IA du poste de dev (audités le 2026-10-25 dans StageKamp)

| Outil | Version | Où | État | Remarque |
| --- | --- | --- | --- | --- |
| Plugin caveman | v4.0.1 (`d262ab38`) | `.claude/settings.json`, marketplace `stagekamp-tools` épinglée par SHA | en place (M2-02) | Hooks Node locaux, aucun appel réseau. |
| Plugin ponytail | v5.3.2 (`16352ac2`) | `.claude/settings.json`, marketplace `stagekamp-tools` épinglée par SHA | en place (M2-02) | Hooks Node locaux ; webhook optionnel vide par défaut. |
| graphify (`graphifyy[sql]`) | 0.9.95 | `~/.local/share/graphify/venv`, skill et hooks dans `.claude/` | en place (M2-02) | Code analysé en local (AST) ; `GRAPHIFY_BACKEND=off`. |

## Non vérifié

- La date à laquelle Google Play exigera `targetSdk` 37 : aucune source officielle trouvée le 2026-10-28.
- La compatibilité croisée Kotlin 2.4.21, Compose Multiplatform 1.12.2 et AGP 9.5.0 : non testée. Le build de M3-01 confirme AGP 9.4.1 ; AGP 9.5.0 est à essayer après le 2026-11-11.
