# Janaza BE

App Android qui aide une famille musulmane en Belgique après un décès. Trois questions, puis la marche à suivre dans l'ordre : qui appeler, quoi faire, quels papiers rassembler.

L'app marche sans réseau et sans compte. Elle ne recommande aucune entreprise et ne répond pas aux questions religieuses.

## Où en est le projet

Milestone 1 terminé, version 0.1.0. La suite est dans [docs/MILESTONES.md](docs/MILESTONES.md).

**À faire avant toute publication :** faire relire le contenu par une pompe funèbre et par une mosquée, et confirmer les numéros du consulat du Maroc. Voir [docs/CONTENU.md](docs/CONTENU.md).

## Lancer l'app

Il faut Android Studio récent, avec le JDK 21 et le SDK Android 37.2.

```bash
./gradlew installDebug                 # installe l'app sur le téléphone branché
./gradlew testDebugUnitTest            # tests unitaires, d'intégration, scénarios et accessibilité
./gradlew connectedDebugAndroidTest    # parcours complets sur émulateur ou téléphone
./gradlew recordRoborazziDebug         # captures de tous les écrans dans app/build/outputs/roborazzi
./gradlew lintDebug                    # Android Lint
```

Sans rien installer : l'APK de chaque push est dans l'onglet Actions, dans l'artefact `janaza-apk` du dernier run « CI ».

## Technique

| Sujet | Choix |
| --- | --- |
| Langage et interface | Kotlin 2.4, Jetpack Compose, Material 3 |
| Architecture | MVVM, Hilt, un module `app` découpé en `domain`, `data` et `ui` |
| Contenu | JSON embarqué (`app/src/main/assets/content`), en français, néerlandais et anglais |
| Données de la famille | DataStore, sur le téléphone seulement, hors sauvegarde Google |
| Build | AGP 9.5.3, R8, minSdk 26, targetSdk 36 |
| Pannes | Firebase Crashlytics, coupé tant que la personne ne l'active pas |

## Intégration continue

- **Chaque push :** tests JVM, captures d'écran, Android Lint, SonarQube, release avec R8 et App Bundle.
- **Sur `main`, ou avec `[e2e]` dans le message de commit :** parcours sur émulateur, puis contrôle de l'APK optimisé par R8.
- **Sur `main` et chaque lundi :** recherche de secrets et de dépendances vulnérables.

Secrets GitHub facultatifs :

| Secret | Sert à |
| --- | --- |
| `JANAZA_KEYSTORE_B64`, `JANAZA_STORE_PASSWORD`, `JANAZA_KEY_ALIAS`, `JANAZA_KEY_PASSWORD` | Signer la release avec la clé Google Play. Sinon, elle est signée avec la clé de debug du dépôt, que tout le monde peut lire : pour les tests seulement |
| `GOOGLE_SERVICES_JSON_B64` | Activer Crashlytics. Sinon, le réglage n'apparaît pas dans l'app |

## Licences

Police Atkinson Hyperlegible Next (SIL OFL 1.1) et icônes Material Symbols (Apache 2.0) : textes complets dans [licenses](licenses).
