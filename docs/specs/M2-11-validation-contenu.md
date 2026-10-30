# M2-11 — Validation du contenu : schémas v1, commande `validateContent`, CI `content.yml`

- **Tâche** : M2-11 (1 DJ). Agents : `architect` (schémas, fait), `backend-dev` (commande et tests), `devops` (workflow et contrôle AR/TR).
- **Exigences** : A2, N10, N11, ADR 0006 (points 2, 3, 5 et amendement du 2026-10-29), ADR 0008 (point 4 et amendement du 2026-10-29).
- **Dépend de** : rien (aucune base). **Débloque** : M1-01 (premier fichier réel), M2-12 (l'import réutilise le même code).

## 1. Ce qui est livré

| Livrable | Où | Qui |
| --- | --- | --- |
| Schémas JSON 2020-12, v1 | `content/schema/common.schema.json`, `checklist.schema.json`, `cemetery.schema.json`, `consulate.schema.json`, `authority.schema.json` | architect (fait) |
| Un exemple fictif valide par schéma | `content/schema/examples/*.yaml` | architect (fait) |
| Lecture, modèle et validation du contenu | `backend/src/main/kotlin/be/mazipro/janaza/content/` | backend-dev |
| Commande `./gradlew validateContent`, branchée sur `check` | `backend/build.gradle.kts` | backend-dev |
| Workflow `content.yml` | `.github/workflows/content.yml` | devops |
| Contrôle d'auteur des textes AR et TR | `infra/ci/check-ar-tr-authors.sh` et son autotest | devops |
| `backend.yml` déclenché aussi par `content/**` | `.github/workflows/backend.yml` | devops |

Les schémas ont été vérifiés le 2026-10-29 avec ajv 8.20 en mode strict (draft 2020-12) : les quatre exemples passent, et les 31 mutations de la section 8.1 donnent le résultat attendu.

## 2. Format du contenu

**Arborescence** (ADR 0006) :

```
content/
  CHANGELOG.md                       ignoré par la validation
  schema/                            ignoré (sauf comme source des schémas)
  checklists/<région>-<destination>.yaml          → checklist.schema.json
  directory/cemeteries/<clé>.yaml                 → cemetery.schema.json
  directory/consulates/<clé>.yaml                 → consulate.schema.json
  directory/authorities/<clé>.yaml                → authority.schema.json
```

Tout autre fichier sous `checklists/` ou `directory/` est une erreur (`layout`), y compris un `.yml` ou un sous-dossier inattendu.

**YAML** :
- UTF-8, un seul document par fichier, analyseur YAML 1.2 ;
- clés dupliquées refusées (comme `STRICT_DUPLICATE_DETECTION` dans StageKamp) ;
- ancres, alias, balises (`!!`) et clés de fusion (`<<`) refusés : `web-public` et `yq` lisent les mêmes fichiers, et un alias cache une modification dans le diff ;
- les heures et les numéros de téléphone s'écrivent entre guillemets (`"09:00"`, `"+3225489340"`). Un analyseur YAML 1.1 lirait `09:00` comme 540 et `NO` comme faux : le schéma refuse alors la valeur au lieu de l'accepter sous une autre forme. C'est aussi pourquoi les conditions des cimetières sont `ALLOWED`, `NOT_ALLOWED`, `UNKNOWN` et non `YES`, `NO`.

**Énumérations** : écrites comme dans l'API (`BRUSSELS`, `BURIAL_BE`, `WITHIN_24H`, `DRAFT`), sauf les statuts de traduction de l'ADR 0008 (`a_traduire`, `a_relire`, `relu`).

**Correspondance des noms de fichiers de checklist** : région `BRUSSELS` → `bxl`, `FLANDERS` → `vl`, `WALLONIA` → `wal` ; destination `BURIAL_BE` → `inhumation`, `REPATRIATION_MA` → `rapatriement-ma`, `REPATRIATION_TR` → `rapatriement-tr`, `REPATRIATION_OTHER` → `rapatriement-autre`, `UNDECIDED` → `pas-encore-decide`. Le nom de fichier garantit l'unicité de (région, destination).

## 3. La commande

```bash
cd backend
./gradlew validateContent                                    # valide ../content
./gradlew validateContent --args="--content=../content --base=build/base-content"
```

- Tâche `JavaExec` sur le `runtimeClasspath`, comme `validate` dans StageKamp (`StageKamp/backend/build.gradle.kts`), main `be.mazipro.janaza.content.ValidateContentKt`. Sans réseau, sans base, sans contexte Spring.
- `--content` : dossier à valider, `../content` par défaut. `--base` : facultatif, le même dossier dans la branche de base (règles de la section 5).
- Branchée sur `check` (`tasks.check { dependsOn("validateContent") }`) : `./gradlew build` valide le contenu réel.
- Les schémas sont lus dans `<content>/schema/`, et préchargés par leur `$id` (domaine `.invalid`, jamais téléchargé).
- La date du jour est celle de Bruxelles (`Europe/Brussels`). La fonction de validation la reçoit en paramètre, pour les tests.

**Sortie** : une ligne par problème, triée par fichier puis par emplacement :

```
content/checklists/bxl-inhumation.yaml: /steps/3/verified_at: date in the future [date]
content/directory/cemeteries/x.yaml: /conditions/shroud: must be one of ALLOWED, NOT_ALLOWED, UNKNOWN [schema]
warning: content/directory/consulates/y.yaml: /verified_at: verified 97 days ago, re-verify (E2) [reverify]
2 errors, 1 warning in 14 files
```

- Une ligne cite le chemin relatif, le pointeur JSON, un message en anglais et l'identifiant de la règle. **Elle ne recopie jamais la valeur trouvée** (règle de StageKamp, `ExtractionSchema.kt`) : un texte peut contenir le numéro de téléphone que la règle `personal-data` vient de détecter. Seule exception : l'empreinte attendue de la règle `translation-hash`, qui n'est pas du contenu.
- Code de sortie : 0 sans erreur (avertissements permis), 1 avec au moins une erreur, 2 pour un usage incorrect (dossier absent, argument inconnu).

**Code partagé avec l'import (M2-12)** : le paquet `be.mazipro.janaza.content` expose une fonction `validate(contentDir, today, baseDir?) : ValidationReport` et le modèle Kotlin des quatre types de fichiers. L'import appelle la même fonction, sans `baseDir`.

**Bibliothèque JSON Schema** : au choix de `backend-dev`, figée dans `docs/VERSIONS.md` avec sa date de vérification. Exigences : draft 2020-12 complet (`if`/`then`/`else`, `contains`, `$ref` entre fichiers, `$defs`, `pattern`), compatible avec Jackson 3 ou isolée de lui, erreurs avec l'emplacement (pointeur JSON) et le mot-clé. Si aucune ne convient, le parcours maison de StageKamp (`uncheckedKeywords`) est étendu, et un test refuse tout mot-clé non couvert.

**Communes connues** : une constante Kotlin `KnownCommunes` (code REFNIS → région) reprend les 19 communes de `V2__create_commune.sql`. Un test Testcontainers vérifie qu'elle est égale au contenu de la table `commune`.

## 4. Règles déterministes (sans branche de base)

Chaque règle a un identifiant, cité dans la sortie et dans le nom des tests.

| Règle | Ce qui est vérifié | Exigence |
| --- | --- | --- |
| `layout` | Fichiers autorisés seulement (section 2) | ADR 0006 |
| `yaml` | UTF-8, un document, pas de clé dupliquée, ni ancre, ni alias, ni balise, ni clé de fusion | ADR 0006 |
| `schema` | Le fichier respecte le schéma de son dossier | A2, N10, N11 |
| `file-name` | Checklist : nom = `<région>-<destination>` du contenu. Annuaire : nom = clé valide (`^[a-z0-9]+(-[a-z0-9]+)*$`, 60 caractères au plus) | ADR 0006 |
| `unique-key` | Une clé d'annuaire n'existe qu'une fois, tous dossiers confondus | ADR 0006 |
| `reference` | `manager` d'un cimetière : une autorité existante. `calls[].key` et `to_verify.ask.key` : `CONSULATE` → un consulat, `COMMUNE` → une autorité de type `COMMUNE`, `INTERCOMMUNALE` → une autorité de type `INTERCOMMUNALE`, `CEMETERY` → un cimetière | A5, B1 |
| `commune` | Tout code REFNIS (`commune`, `conditions.residents.communes`) est dans `KnownCommunes`. Une fiche avec `commune` a la région de cette commune. Au plus une autorité `COMMUNE` par commune | B1, A5 |
| `step-id` | Identifiants d'étapes uniques dans le fichier, absents de `retired_step_ids` ; identifiants de `reviewers` uniques | A3, ADR 0006 |
| `step-order` | Les moments des étapes ne reculent jamais : `NOW`, puis `WITHIN_24H`, `WITHIN_72H`, `AFTER` | A2 |
| `reviewed-by` | Tout identifiant de `reviewed_by` (étape, summary) existe dans `reviewers` | N11 |
| `published-review` | Checklist `PUBLISHED` : chaque étape et le summary sont relus par au moins un relecteur `FUNERAL_HOME` et un `MOSQUE` | N11 |
| `date` | Toute date (`verified_at`, `reviewed_at`, `places.verified_at`) est une vraie date (pas de 2026-02-30), au plus aujourd'hui à Bruxelles, au moins 2000-01-01 | N10 |
| `hours` | `opens` < `closes` ; `time_zone` est un fuseau IANA connu de `ZoneId` | A5 |
| `cost-range` | `min_eur` ≤ `max_eur` | A2 |
| `translation-hash` | Pour chaque traduction `a_relire` ou `relu`, `fr_hash` = les 16 premiers caractères hexadécimaux du SHA-256 des octets UTF-8 du texte FR. Sinon : « FR text changed: update the translation, set status a_relire, fr_hash <attendu> » | ADR 0008, point 4 |
| `trimmed` | Toute chaîne est sans espace en début ni en fin, sans caractère de contrôle (sauf le saut de ligne dans un texte), sans NUL ni surrogat isolé | ADR 0006 |
| `personal-data` | (a) Aucun texte (FR et traductions), nom, adresse, libellé de source ou nom de relecteur ne contient un numéro de téléphone ou une adresse e-mail. Reprendre la détection de StageKamp (`extraction/Contacts.kt` : `DIGIT_CHAIN`, `EMAIL`), qui distingue une date (« 29/11/2018 ») d'un numéro. (b) Un portable belge (`+324…`) dans `phones` et une adresse de la forme `prénom.nom@` (`^[a-z]+\.[a-z]+@`) ne sont acceptés que s'ils figurent dans `contacts.confirmed_public`. (c) Chaque entrée de `confirmed_public` correspond à un numéro ou à l'e-mail du fichier | N7, ADR 0006, point 5 |

**Avertissements** (n'échouent jamais) :
- `reverify` : `verified_at` (fiche, étape, critère, places) date de plus de 90 jours. C'est le rappel interne de revérification des fiches YAML (E2, ADR 0006, point 8) pour `content-researcher` ;
- `stale` : plus de 180 jours, la règle s'affiche aux familles avec un avertissement (N10).

Les seuils viennent du composant de fraîcheur de M2-12 (`be.mazipro.janaza.content.rules`), pour qu'il n'y ait qu'une définition.

## 5. Règles qui comparent avec la branche de base (`--base`)

Elles empêchent qu'une checklist relue change sans nouvelle relecture (N11) et qu'un identifiant d'étape soit réutilisé (A3). Elles ne s'appliquent qu'aux checklists présentes dans les deux versions.

| Règle | Ce qui est vérifié |
| --- | --- |
| `retired-step` | Un identifiant d'étape de la base absent de la nouvelle version figure dans son `retired_step_ids`. Un identifiant retiré dans la base le reste |
| `reviewer-append-only` | Une entrée de `reviewers` de la base, si elle existe encore, est inchangée (même type, nom, date). On ajoute une relecture, on ne la réécrit pas |
| `review-after-change` | Si le **contenu relu** d'une étape ou du summary diffère de la base, ou si l'étape est nouvelle, son `reviewed_by` ne contient aucun relecteur déjà présent dans la base |

Le **contenu relu** est l'élément sans `sources`, `verified_at` ni `reviewed_by`, et sans les traductions (`nl`, `ar`, `tr`) de ses textes : ce sont les textes FR, la structure (moment, lieux du décès, documents, coût, appels) et `to_verify`. Une revérification (`verified_at`), une nouvelle source ou une traduction ne demandent pas de nouvelle relecture ; changer un délai, un document ou lever un « à vérifier » en demandent une. Pour publier après un changement, l'équipe ajoute une entrée de relecture datée et la cite dans les étapes relues, ou repasse la checklist en `IN_REVIEW`.

## 6. Workflow `.github/workflows/content.yml` (devops)

```yaml
name: Content

on:
  push:
    branches: [main]
    paths: ["content/**", ".github/workflows/content.yml", "infra/ci/check-ar-tr-authors.sh"]
  pull_request:
    paths: ["content/**", ".github/workflows/content.yml", "infra/ci/check-ar-tr-authors.sh"]

permissions:
  contents: read

concurrency:
  group: content-${{ github.ref }}
  cancel-in-progress: true
```

Job unique « Validate content », `ubuntu-latest`, 15 minutes au plus :
1. `actions/checkout`, épinglé par SHA comme dans `backend.yml` (`3d3c42e5aac5ba805825da76410c181273ba90b1 # v7.0.1`), avec `persist-credentials: false` et `fetch-depth: 0` (commits de la PR et branche de base).
2. `actions/setup-java` (`b843ebf9b913146b38da2eaa7aeddf76074ae1ad # v6.1.0`, Temurin 25) et `gradle/actions/setup-gradle` (`8da46b539cd8fe6ab27ca75128919a18d757604c # v6.4.1`).
3. Base : `github.event.pull_request.base.sha` pour une PR, `github.event.before` pour un push (ignorée si c'est `0000…`, premier push). Extraction : `mkdir -p backend/build/base-content && git archive "$BASE" content | tar -x --strip-components=1 -C backend/build/base-content`.
4. `./gradlew validateContent --args="--content=../content --base=build/base-content"` dans `backend/`.
5. `infra/ci/check-ar-tr-authors.sh "$BASE" "$GITHUB_SHA"`.

Aucun secret, aucune action non épinglée, aucune étape `npm`. Et `backend.yml` ajoute `content/**` à ses `paths`, puisque son `build` exécute désormais `validateContent` (et l'import de M2-12).

## 7. Contrôle d'auteur des textes AR et TR (devops)

ADR 0008, point 4 : un commit qui ajoute ou modifie un texte arabe ou turc ne porte pas le trailer `Co-Authored-By: Claude`.

`infra/ci/check-ar-tr-authors.sh <base> <head>` :
- pour chaque commit de `base..head` dont le message contient une ligne `Co-Authored-By: Claude` (sans tenir compte de la casse) ;
- pour chaque fichier `content/**/*.yaml` modifié par ce commit, il extrait l'ensemble des valeurs `text` situées sous une clé `ar` ou `tr`, avant (`<commit>^`) et après (`<commit>`) ;
- il échoue si l'ensemble d'après contient une valeur absente de l'ensemble d'avant. Il cite le commit et le fichier, jamais le texte.

Permis à un commit de Claude : créer `{ status: a_traduire }`, changer le `status` ou le `fr_hash` d'une traduction AR ou TR sans toucher son texte (après une modification du FR), retirer un texte. Outil suggéré : `yq` v4 (préinstallé sur `ubuntu-latest`). Le script a un `--self-test`, comme `check-fictitious-names.sh`, qui construit un dépôt git temporaire et rejoue les cas de la section 8.4.

## 8. Tests (tester vérifie)

Tests JUnit dans `backend/src/test/kotlin/be/mazipro/janaza/content/`, données dans `backend/src/test/resources/content-cases/<cas>/` (un mini-dossier `content/` par cas). Toutes les données sont fictives (`Fictif`, `example.org`).

### 8.1 Schémas

- Chaque exemple de `content/schema/examples/` est valide pour son schéma (4 tests).
- Les mutations suivantes de l'exemple donnent le résultat indiqué (vérifiées avec ajv le 2026-10-29 ; le test Kotlin les rejoue) :

| Schéma | Mutation | Attendu |
| --- | --- | --- |
| checklist | relecteur `MOSQUE` retiré d'une checklist `PUBLISHED` | refus |
| checklist | `DRAFT` sans relecteur | accepté |
| checklist | `UNDECIDED` avec `summary` ; `BURIAL_BE` sans `summary` | refus, refus |
| checklist | `UNDECIDED` sans `summary` | accepté |
| checklist | `ar: {status: a_traduire, text: …}` | refus |
| checklist | `relu` sans relecteur ; `a_relire` avec relecteur | refus, refus |
| checklist | texte sans `tr` | refus |
| checklist | coût `RANGE` sans `max_eur` ; `FREE` avec `min_eur` | refus, refus |
| checklist | appel `MOSQUE` avec `key` | refus |
| checklist | moment inconnu ; source `http://` ; identifiant `Constat_Medical` ; titre de 121 caractères ; propriété inconnue ; date `28/10/2026` | refus (6) |
| cemetery | `EXISTING` sans `location` | refus |
| cemetery | `PLANNED` sans `location` ni `address` | accepté |
| cemetery | `RESIDENTS_ONLY` sans communes ; `shroud: false` (YAML 1.1) ; latitude et longitude inversées ; `places` sans source ; heure lue comme entier | refus (5) |
| consulate | `always_open` et `hours` ensemble ; pays `mar` ; numéro `02 548 93 40` | refus (3) |
| authority | `COMMUNE` sans `commune` | refus |
| authority | `INTERCOMMUNALE` sans `commune` ; `contacts: {}` | accepté, accepté |

- Les propriétés et les propriétés requises de chaque schéma correspondent aux classes du modèle Kotlin (ADR 0006, conséquences ; ADR 0009 de StageKamp).

### 8.2 Règles

- Un cas valide complet (une checklist `PUBLISHED`, une `UNDECIDED`, un cimetière, un consulat, deux autorités, avec des références croisées) : aucune erreur, aucun avertissement à la date du test.
- Un cas par règle de la section 4, qui produit exactement l'erreur attendue (identifiant de règle et pointeur JSON). Les cas limites : date d'aujourd'hui acceptée et demain refusée, à 23 h 30 UTC la veille d'un changement de jour à Bruxelles ; `closes: "24:00"` accepté ; `min_eur = max_eur` accepté ; portable `+324…` refusé puis accepté dans `confirmed_public` ; entrée de `confirmed_public` orpheline refusée ; « Ordonnance du 29/11/2018 » accepté dans une source (une date n'est pas un numéro).
- `translation-hash` : empreinte correcte acceptée ; FR modifié refusé, avec l'empreinte attendue dans le message ; `a_traduire` ignoré.
- `yaml` : clé dupliquée, ancre, alias, deux documents, fichier en Latin-1 : chacun refusé. `opens: 09:00` sans guillemets et `shroud: NO` : refusés ou lus comme les chaînes `"09:00"` et `"NO"`, jamais acceptés sous une autre valeur.
- Avertissements à 90 et 91 jours, à 180 et 181 jours (seuils exclusifs : « plus de »).

### 8.3 Branche de base

- Étape supprimée sans `retired_step_ids` : refus ; avec : accepté ; identifiant retiré qui revient : refus ; identifiant retiré qui disparaît de la liste : refus.
- Étape dont le titre FR change en gardant ses relecteurs : refus ; même changement avec une nouvelle entrée de relecture citée : accepté ; seuls `verified_at`, une source ou une traduction NL changent : accepté.
- Nouvelle étape qui cite un relecteur de la base : refus.
- Entrée de relecture de la base dont la date change : refus ; supprimée : accepté.

### 8.4 Commande, CI et contrôle AR/TR

- Codes de sortie 0, 1 et 2 ; format de sortie de la section 3 ; un cas avec un numéro de téléphone dans un texte : le numéro n'apparaît pas dans la sortie.
- `KnownCommunes` égale la table `commune` (Testcontainers).
- Le contenu réel du dépôt (`content/`) est valide : c'est `check`.
- `check-ar-tr-authors.sh --self-test` : un commit avec le trailer qui ajoute un texte `ar` échoue ; le même commit sans trailer passe ; un commit avec le trailer qui ne touche que le FR et le NL passe ; un commit avec le trailer qui crée `{status: a_traduire}` ou change seulement le `fr_hash` d'une traduction `tr` passe ; un commit avec le trailer qui modifie un texte `tr` existant échoue.
- `content.yml` : une PR qui casse un fichier de `content/` est rouge (vérifié une fois par devops sur une branche de test, noté dans la PR).

Pas de changement d'`OpenApiDocumentTests` ni de l'e2e : M2-11 n'ajoute aucun endpoint.

## 9. Hors périmètre

- L'import en base, les révisions et `content_import` (M2-12).
- Le contenu réel : `bxl-inhumation.yaml` (M1-01), les fiches cimetières, consulats et autorités (à planifier, voir le rapport de l'architecte).
- L'export lisible pour la relecture des partenaires (ADR 0006, point 4) : page HTML ou PDF générée depuis le YAML, à planifier avant la relecture de janvier.
- La détection de noms de personnes : aucune heuristique fiable. La consigne est dans les descriptions des schémas, et la revue du diff la vérifie.
- Les fichiers `translations.yaml` de l'UI (ADR 0008, point 3) : ils arrivent avec chaque module.

## Amendement du 2026-10-30 : contrôle d'auteur des textes AR et TR étendu à `mobile/` et à l'écriture arabe

Sources : revue tech-lead du sprint 2 ; ADR 0008, point 4 (« à compléter quand chaque module arrive »), amendement du 2026-10-29 (point 4) et amendement du 2026-10-30 (statut `relu` réservé aux humains). Cet amendement remplace la section 7 et complète la section 8.4. Les fichiers `translations.yaml` de l'UI ne sont plus hors périmètre (section 9) pour ce contrôle.

### Ce qui change

La section 7 décrivait un contrôle limité à `content/**/*.yaml`, qui comparait des ensembles de valeurs `text` et laissait un commit de Claude changer un statut. Désormais :
- le contrôle couvre `content/` et `mobile/` ;
- il compte les textes (un doublon est un ajout) au lieu de comparer des ensembles ;
- il refuse qu'un commit de Claude enregistre une relecture.

### Règle

Sont contrôlés les commits de la plage dont le message contient une ligne `Co-Authored-By: Claude` (sans tenir compte de la casse ; un co-auteur en `@anthropic.com` compte aussi). Pour chacun, le script lit les fichiers ajoutés, modifiés ou renommés sous `content/` et `mobile/` et les compare à leur parent (à l'ancien chemin pour un fichier renommé). Une fusion est comparée à chacun de ses parents : ce qu'un parent avait déjà n'est pas nouveau.

1. **TEXT** : les textes AR et TR sont comptés avec leur langue, sur l'ensemble des fichiers que le commit modifie. Après le commit, ils ne doivent pas être plus nombreux qu'avant.
   - Permis : retirer un texte ; déplacer un texte entre deux fichiers modifiés par le même commit. Exemple : le FR a changé, et un texte TR relu de `values-tr/strings.xml` revient en brouillon dans `translations.yaml`.
   - Refusé : ajouter, modifier, copier ou dupliquer un texte, ou le faire passer d'une langue à l'autre.
   - Ce qui compte comme texte :
     - dans `content/**/*.y(a)ml` et `mobile/**/translations.y(a)ml` : toute valeur sous une clé `ar` ou `tr`, sauf les métadonnées (`status`, `fr_hash`, `reviewed_by`, `reviewed_at`, `reviewer`, `date`, et `fr_sha256` du premier format mobile). Un champ inconnu compte comme un texte ;
     - dans tout fichier XML d'un dossier `mobile/**/values-ar…` ou `values-tr…`, qualificatifs compris (`values-ar-rMA`, `values-b+tr+TR`, `values-mcc206-tr`) : le contenu de chaque `<string>` et `<item>` tel qu'il est écrit, balisage et chaînes vides compris, et tout autre nœud texte. Android et Compose Multiplatform lisent en effet tous les fichiers XML d'un dossier `values`.
2. **REVIEWED** (amendement du 2026-10-30 de l'ADR 0008) : la règle porte sur les mêmes fichiers YAML, dans `content/` comme dans `mobile/`.
   - Une traduction AR ou TR dont le statut n'est ni `a_traduire` ni `a_relire` (statut absent compris) compte tout entière : son statut, son relecteur, sa date, son empreinte et, dans `content/`, son texte.
   - Ces traductions ne doivent pas être plus nombreuses après le commit qu'avant. Un commit de Claude ne peut donc ni faire passer une traduction à `relu`, ni changer le relecteur, la date ou l'empreinte d'une traduction relue, ni transférer une relecture d'un texte à un autre.
   - Permis : déplacer une traduction relue avec son texte (clé renommée, étape déplacée) ; la repasser à `a_relire` ou à `a_traduire`.
   - Modifier le texte d'une traduction relue enfreint TEXT et REVIEWED à la fois.
3. **SCRIPT** : la règle porte sur tout fichier sous `content/` et `mobile/`, où que soit la ligne (sous `fr`, dans un libellé, un commentaire YAML, du code, un test).
   - Refusé : une ligne que le fichier n'avait pas déjà et qui contient un point de code d'écriture arabe, tel quel ou échappé (`\uXXXX`, paire de substitution UTF-16, `\UXXXXXXXX`, `\u{X}`, `&#xX;`, `&#N;`). Un nom de fichier qui en contient un est refusé aussi.
   - Les lignes sont comparées sans leur indentation : réindenter, déplacer une ligne dans son fichier ou renommer le fichier est permis.
   - Blocs couverts : U+0600–06FF, 0750–077F, 0870–08FF, FB50–FDFF, FE70–FEFE, 10E60–10E7F, 10EC0–10EFF, 1EC70–1ECBF, 1ED00–1ED4F et 1EE00–1EEFF. U+FEFF, la marque d'ordre des octets, n'est pas de l'arabe.
   - Le turc n'a pas d'écriture propre : seule la règle TEXT le couvre.
4. **Fichier illisible** : il est refusé, car le contrôle ne peut pas prouver qu'il n'ajoute aucun texte. Sont concernés :
   - un YAML ou un XML que le script ne peut pas analyser ;
   - un XML avec `DOCTYPE` ou `ENTITY` ;
   - un fichier texte (d'après son extension) qui n'est ni en UTF-8 ni en UTF-16/32 avec marque d'ordre des octets.

   Les fichiers binaires (images, polices, jars) sont ignorés.

Ce qui reste permis à un commit de Claude :
- créer `{ status: a_traduire }` ;
- repasser une traduction AR ou TR à `a_relire`, avec la nouvelle empreinte, ou à `a_traduire`, sans changer son texte ;
- retirer un texte ;
- déplacer un texte, ou une traduction relue avec son texte, entre des fichiers que le même commit modifie ;
- tout changer en FR et en NL.

Seul un commit sans le trailer, fait par un humain, ajoute un texte AR ou TR ou enregistre une relecture.

### Sortie, outillage et CI

- La sortie donne le commit, le fichier et la règle, jamais le texte ; un caractère arabe dans un nom de fichier s'affiche « ? ». Les codes de sortie restent 0, 1 et 2.
- Analyseur YAML : PyYAML, ou à défaut yq v4. Python lit le XML avec sa bibliothèque standard.
- `content.yml` (sur `content/**`) et `mobile.yml` (job « Authors of the AR and TR texts », sur `mobile/**`) lancent le même script, avec `fetch-depth: 0`, la même logique de base et de tête, et l'autotest d'abord. Chacun contrôle tous les commits de la plage, sous les deux dossiers.

### Tests (complète la section 8.4)

- `check-ar-tr-authors.sh --self-test` rejoue 73 cas avec chaque analyseur présent. Tous les textes de test sont des substituts français fictifs ; les points de code arabes sont des chiffres, des signes de ponctuation ou des diacritiques isolés, créés à l'exécution dans le dépôt temporaire.
  - Cas de la section 8.4, toujours valables.
  - `mobile/`, ressources XML : `values-ar` et `values-tr` avec leurs qualificatifs ; un autre fichier XML de `values-tr` ; `plurals` ; `string-array` ; balisage ajouté ; chaîne vide ; texte dupliqué sous une autre clé ; XML illisible ou avec `DOCTYPE`.
  - `mobile/`, `translations.yaml` : brouillons AR et TR ajoutés ou modifiés ; brouillon passé à `relu` ; relecteur ou empreinte modifiés ; clé renommée ; texte TR repassé en brouillon (permis) ou copié (refusé).
  - `content/`, REVIEWED : brouillon AR passé à `relu` par Claude (refusé), le même passage sans trailer (permis) ; `reviewed_by`, `reviewed_at` ou `fr_hash` changés sur une traduction relue ; traduction relue écrite depuis `a_traduire` ; relecture transférée entre deux textes TR de même texte FR.
  - SCRIPT :
    - caractère arabe sous `fr`, dans un libellé, dans un commentaire YAML, dans un commentaire de `translations.yaml` ;
    - échappements YAML, Kotlin et Swift, références de caractère XML, fichier UTF-16, nom de fichier ;
    - ligne humaine réindentée et fichier renommé (permis), ligne copiée dans un autre fichier (refusé) ;
    - fichier hors périmètre (permis), fichier binaire (ignoré), fichier texte qui n'est pas en UTF-8 (refusé), marque d'ordre des octets (permise) ;
    - fusion qui apporte une ligne humaine (permise).
  - Bornes de chaque bloc d'écriture arabe et leurs voisins immédiats, sous six formes.
  - Fusions qui modifient ou dupliquent un texte que les deux parents avaient.
- Test de mutation fait par devops le 2026-10-30 : 23 mutants du script (une règle désactivée, un bloc retiré, U+FEFF ajouté, échappements ignorés, statut absent non compté…) ; l'autotest les tue tous.
- Lancé sur le dépôt réel le 2026-10-30, sur `main..HEAD` et `--all HEAD`, avec PyYAML et yq : aucune violation.

### Limites connues

- Non détectés :
  - un texte turc placé hors des fichiers de la règle TEXT (sous `fr`, dans du code Kotlin, dans un commentaire XML de `values-tr`) ;
  - de l'arabe construit à l'exécution (`Char(0x627)`) ou encodé en pourcentage dans une URL ;
  - les attributs XML.
- Dans `mobile/`, une traduction relue n'a pas de texte dans `translations.yaml` : son texte est dans `values-*/strings.xml`. Une relecture peut donc passer d'une clé à une autre clé de même texte FR, si leurs textes changent de place en même temps. Pour fermer ce cas, il faudrait relier chaque clé de `translations.yaml` à son texte dans les ressources du module.
- Un texte qui quitte un fichier supprimé par le commit, ou un fichier renommé que git ne reconnaît pas (plus de 50 % modifié), est refusé. Le contrôle est alors plus strict, pas moins : il faut faire le renommage et la réécriture dans deux commits.
- `web-admin/` et `web-public/` ne sont pas encore contrôlés : il faudra les ajouter à leur arrivée (ADR 0008, point 4).
- Le contrôle repose sur le trailer, qui est une convention et non une garantie technique (ADR 0008, conséquences).
