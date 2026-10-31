# Sprint 3 — Cimetières hors de la Région, schéma v1 en mode strict d'ajv, `fr_hash`, et export de relecture (M1-05)

- **Tâches** :
  - point de revue « Sprint 3 (architect → backend-dev) » (0,5 DJ) ;
  - **M1-05**, export lisible des checklists pour la relecture des partenaires (0,5 DJ, reporté du sprint 2).
- Agents : `backend-dev` (migration, règles, commande d'export), `tester` (garde ajv dans `e2e/`), `content-researcher` (codes REFNIS, puis fiches de Forest et d'Etterbeek dans une tâche de contenu).
- Pas de passage `privacy-officer` : aucune donnée personnelle (le contenu n'en contient pas, `validateContent` le vérifie).
- **Exigences** : B1, B5, N10, N11, A2, ADR 0003 (amendement du 2026-10-29, « cemetery »), ADR 0006 (point 4, amendements du 2026-10-29).
- **Dépend de** : rien. Ce lot peut commencer le premier jour du sprint, en parallèle de M2-15 : il ne touche ni `security/` ni `account/`.
- **Numéro de migration** : `V8`, si ce lot est fusionné le premier (sinon, renuméroter avant la fusion, voir la spec M2-15, section 3).

## Partie A — Commune du lieu distincte de la commune gestionnaire

### A.1 Constat

- Le schéma v1 permet déjà le cas :
  - `commune` d'un cimetière est « la commune où se trouve le cimetière (pas forcément celle du gestionnaire) » ;
  - le gestionnaire est `manager`, une fiche d'autorité.
- Ce qui bloque : la table `commune` ne contient que les 19 communes bruxelloises (V2, reprise de StageKamp). Le cimetière de Forest est à Alsemberg (Beersel), celui d'Etterbeek à Wezembeek-Oppem, deux communes flamandes. Résultat :
  - `validateContent` refuse leur `commune` (règle `commune` : « is not a commune of the commune table », `KnownCommunes`) ;
  - l'import échouerait sur la clé étrangère `cemetery.commune_nis → commune`.
- Aucune règle de `validateContent` n'exige que la commune du lieu soit celle du gestionnaire : rien à changer de ce côté.

### A.2 Décision

Ajouter à `commune` les communes hors Région qui accueillent un cimetière géré par une commune bruxelloise, avec leur région (`FLANDERS`). Pas de nouvelle colonne : `cemetery.commune_nis` est déjà la commune du lieu et référence déjà `commune`.

```sql
-- V8__add_communes_hosting_brussels_cemeteries.sql
-- Communes outside the Brussels-Capital Region where a Brussels commune manages a cemetery (review point of sprint 3):
-- Forest's cemetery lies in Alsemberg (Beersel), Etterbeek's in Wezembeek-Oppem. A cemetery's commune is the commune of
-- the place (content/schema/cemetery.schema.json, "commune"), its manager may be another commune (manager_key), and
-- its region is the region of the place. These rows serve the directory only: no zone subscription in V1 (M2-31).
-- Source: Statbel, TU_COM_REFNIS (nomenclature in force on <date of verification>), as V2.
INSERT INTO commune (nis_code, name_fr, name_nl, region) VALUES
    ('23003', 'Beersel', 'Beersel', 'FLANDERS'),
    ('23103', 'Wezembeek-Oppem', 'Wezembeek-Oppem', 'FLANDERS');
```

- **Codes REFNIS à confirmer** par `content-researcher` dans la nomenclature Statbel en vigueur, avant la fusion. La date de vérification remplace `<date of verification>`.
- La migration a été appliquée le 2026-10-31 sur `postgis/postgis:18-3.6` après V1 à V7 : un cimetière dont `commune_nis = '23003'` et dont le gestionnaire est une commune bruxelloise s'insère sans erreur.
- `KnownCommunes` reçoit les deux codes avec `Region.FLANDERS`. `KnownCommunesTests` vérifie déjà l'égalité avec la table.
- Description de `commune` dans `cemetery.schema.json`, complétée : « Peut être hors de la Région bruxelloise : une commune de la table `commune` (V2, V8), par exemple 23003 (Beersel) pour le cimetière de Forest à Alsemberg. »

### A.3 Conséquences

- **Région d'un cimetière** = région de son lieu (amendement de l'ADR 0003 du 2026-10-29, inchangé). Ces deux cimetières sont donc `FLANDERS` : c'est le décret flamand sur les funérailles qui s'y applique. Les conditions de leurs fiches portent une source et une région flamandes (N10). C'est un point pour la tâche de contenu qui les ajoutera, pas pour ce lot.
- **`GET /api/v1/communes`** les liste. Avec `?region=BRUSSELS`, ils n'y sont pas. Les listes de choix d'une commune utilisent ce filtre :
  - recherche (B5) et commune du décès (A5) dans l'app ;
  - zones d'abonnement (M2-31).
- **M2-31** : le contour (`boundary`) n'est exigé que pour les communes où l'on peut s'abonner (`BRUSSELS` en V1). Ces deux lignes n'en ont pas besoin. La migration du contour de M2-31 doit l'accepter (colonne nullable, ou contrainte limitée à `BRUSSELS`).
- **`GET /api/v1/cemeteries`** :
  - `region=BRUSSELS` exclut ces deux cimetières. L'app synchronise l'annuaire **sans filtre de région** (N4). Le texte « ou avec `region=BRUSSELS` » de la spec M2-13 (section 1) est à lire « sans filtre » : note pour `mobile-dev` (M3-07) ;
  - pour que l'app puisse dire « géré par la commune de Forest », `manager` reçoit `commune` (`nisCode`, `nameFr`, `nameNl`) et `region`, lus sur la fiche d'autorité. Ajout compatible : deux propriétés de plus.
- `residentOf` ne change pas : c'est la commune d'habitation du défunt.

### A.4 Tests

- `CemeteryTableTests` : un cimetière à Beersel, géré par une commune bruxelloise, s'insère.
- `KnownCommunesTests` : 21 communes, régions justes.
- `ValidateContentCommandTests` : une fiche de cimetière avec `commune: "23003"` et un gestionnaire bruxellois est valide ; avec un code absent de la table, elle est refusée comme avant.
- `CemeteryApiTests` :
  - `region=FLANDERS` renvoie le cimetière d'essai à Beersel, `region=BRUSSELS` ne le renvoie pas ;
  - `manager.commune` et `manager.region` sont renseignés.
- `CommuneApiTests` : sans filtre, 21 communes ; avec `region=BRUSSELS`, 19.

## Partie B — `checklist.schema.json` et le mode `strictRequired` d'ajv

### B.1 Constat (vérifié le 2026-10-31)

Avec ajv 8.20.0 (celui de `e2e/node_modules`), `new Ajv2020({ strict: true, strictRequired: true })` :
- refuse de compiler les schémas : « required property "summary" is not defined at …/checklist.schema.json#/allOf/0/then/not (strictRequired) » ;
- une fois ce cas corrigé, d'autres apparaissent :
  - `common` : `translation` (`a_relire`, `relu`), `call_target`, `phone` ;
  - `checklist` : `cost` ;
  - `cemetery` : `residents`, `location` ;
  - `authority` : `commune`.

La règle d'ajv : toute propriété nommée dans `required` doit être définie dans `properties` du même objet de schéma. Sinon, elle doit être dans le contexte qu'ajv hérite, ce qui n'est pas le cas sous `not` ni sous certains `then`.

### B.2 Correction (une seule règle, appliquée partout)

1. Une propriété **interdite** s'écrit `"properties": { "x": false }`, jamais `"not": { "required": ["x"] }` (ni `not` + `anyOf` de `required`). C'est équivalent : la propriété, si elle est présente, doit valider `false`.
2. Tout objet de schéma qui a `required` déclare ces propriétés dans **ses propres** `properties`, avec `true` quand la contrainte est définie ailleurs.

| Fichier, emplacement | Avant | Après |
| --- | --- | --- |
| `checklist`, `allOf[0].then` | `{"not": {"required": ["summary"]}}` | `{"properties": {"summary": false}}` |
| `checklist`, `allOf[0].else` | `{"required": ["summary"]}` | `{"required": ["summary"], "properties": {"summary": true}}` |
| `checklist`, `$defs.cost.then` | `{"required": ["min_eur", "max_eur"]}` | `+ "properties": {"min_eur": true, "max_eur": true}` |
| `checklist`, `$defs.cost.else` | `{"not": {"anyOf": [{"required": ["min_eur"]}, {"required": ["max_eur"]}]}}` | `{"properties": {"min_eur": false, "max_eur": false}}` |
| `common`, `$defs.translation.allOf[1].then` (`a_relire`) | `{"required": ["text", "fr_hash"], "not": {"anyOf": [{"required": ["reviewed_by"]}, {"required": ["reviewed_at"]}]}}` | `{"required": ["text", "fr_hash"], "properties": {"text": true, "fr_hash": true, "reviewed_by": false, "reviewed_at": false}}` |
| `common`, `$defs.translation.allOf[2].then` (`relu`) | `{"required": ["text", "fr_hash", "reviewed_by", "reviewed_at"]}` | `+ "properties"` avec ces quatre propriétés à `true` |
| `common`, `$defs.call_target.then` | `{"not": {"required": ["key"]}}` | `{"properties": {"key": false}}` |
| `common`, `$defs.phone.not` | `{"required": ["always_open", "hours"]}` | `{"required": ["always_open", "hours"], "properties": {"always_open": true, "hours": true}}` (« pas les deux » : reste un `not`) |
| `cemetery`, `conditions.residents.then` | `{"required": ["communes"]}` | `+ "properties": {"communes": true}` |
| `cemetery`, `then` (racine) | `{"required": ["location"]}` | `+ "properties": {"location": true}` |
| `authority`, `then` | `{"required": ["commune"]}` | `+ "properties": {"commune": true}` |

**Vérifié le 2026-10-31** sur une copie des schémas :
- compilation sans erreur avec `strict: true` et `strictRequired: true` ;
- **mêmes résultats de validation qu'avant** pour les 26 fichiers de `content/` et les 4 exemples de `content/schema/examples/` (tous valides) ;
- même résultat pour deux mutations négatives (checklist `UNDECIDED` avec `summary`, checklist d'inhumation sans `summary`), refusées avant et après.

### B.3 Ce que backend-dev vérifie

- `ContentSchemaTests` et `ValidateContentCommandTests` passent sans changement de leurs attentes. Le validateur (`com.networknt:json-schema-validator` 3.0.6) accepte les sous-schémas booléens de la draft 2020-12.
- Le test qui compare les propriétés requises du schéma aux classes Kotlin (ADR 0006, conséquences) ignore les `properties` à `true` ou `false` posées dans un `then`, un `else` ou un `not` : ce ne sont pas des propriétés de premier niveau.
- Une phrase dans la description de `common.schema.json` (racine) : « Règle de rédaction : une propriété interdite s'écrit "x": false ; tout objet qui a required déclare ces propriétés dans ses propres properties (mode strict d'ajv). »

### B.4 Garde

- `e2e/tests/content/content-schemas.spec.ts` (tester) compile les cinq schémas avec ajv `strict: true` (tous les modes stricts) et valide les exemples de `content/schema/examples/`.
- Il n'appelle pas l'API. Il tourne avec le reste de l'e2e en CI.
- Le jour où `web-public` (M2-29) lira les mêmes schémas avec ajv, il partira de schémas qui compilent en mode strict.

## Partie C — `fr_hash` toujours entre guillemets

- En YAML 1.2 (schéma de base), une empreinte faite de chiffres (`1234567890123456`) est lue comme un entier. Une empreinte comme `12e4567890123456` est lue comme un nombre à virgule. Le schéma la refuse alors (« must be string »), sans dire pourquoi.
- **Règle** : `fr_hash` s'écrit **toujours** entre guillemets, quelle que soit sa valeur. Aujourd'hui, le seul `fr_hash` du contenu ne l'est pas : backend-dev le met entre guillemets dans ce lot. Le fichier n'est pas relu par un partenaire, donc c'est un changement de forme sans nouvelle séance de relecture.
- Description de `fr_hash` dans `common.schema.json` : ajouter « Toujours entre guillemets : sans eux, YAML lit 16 chiffres comme un nombre. »
- Messages de `validateContent` :
  - la règle `translation-hash` écrit la valeur attendue entre guillemets : `fr_hash "<attendu>"` ;
  - quand `fr_hash` n'est pas une chaîne, l'erreur du schéma est complétée : « write it between quotes ».
- Test : un fichier avec `fr_hash: 1234567890123456` est refusé avec ce message.

## Partie D — M1-05 : export lisible pour la relecture des partenaires (ADR 0006, point 4)

### D.1 Besoin

Les partenaires (au moins une mosquée et une pompe funèbre, N11) relisent les checklists en janvier. Ils ne travaillent pas sur GitHub : on leur envoie une version lisible, générée depuis le YAML. L'équipe note ensuite leur accord dans `reviewers`, dans `reviewed_by` et dans `content/CHANGELOG.md`.

### D.2 Commande

```text
./gradlew exportChecklistReview
./gradlew exportChecklistReview --args="--content=../content --out=build/review --commit=<sha>"
```

- Une fonction `main` en Kotlin, comme `validateContent` (`content/export/ReviewExport.kt`), lancée sur le poste de développement. Pas de contexte Spring, pas de base.
- Elle valide d'abord le contenu avec le même code que `validateContent`. Si le contenu a une erreur, elle n'écrit rien (code de sortie 1). Mauvais usage : 2.
- Une page HTML **autonome** par checklist : `build/review/<fichier>-<16 premiers caractères du SHA-256>.html` (le dossier `build/` est ignoré par git).
- Pour un PDF, on imprime la page depuis le navigateur (« Enregistrer en PDF »). Pas de bibliothèque PDF.

### D.3 Contenu de la page

- **En-tête** :
  - titre (région et destination en mots : « Bruxelles — inhumation en Belgique ») et statut du fichier ;
  - « Version à relire : empreinte `<SHA-256 complet du fichier>` », et le commit si `--commit` est donné ;
  - date de génération (Bruxelles) ;
  - une phrase qui explique la relecture : « Merci de vérifier chaque étape. Notez vos remarques dans la case prévue. Ce document est relu par une mosquée et une pompe funèbre avant publication dans l'application. »
- **Résumé** (`summary`) : délais, coût, documents, qui peut assister.
- **Chaque étape, dans l'ordre du fichier** :
  - identifiant (petit, pour s'y référer au téléphone), moment, titre, détails ;
  - qui, où, documents (avec leur rôle), coût ;
  - sources (libellé et URL écrite en entier, lisible sur papier), date de vérification, et l'avertissement « vérifiée il y a plus de 180 jours » le cas échéant (N10) ;
  - « À vérifier auprès de : … » (`to_verify.ask`) ;
  - relectures précédentes : « Relue par une mosquée partenaire le … ». Le nom de l'organisation n'apparaît que si `name_public` est vrai (ADR 0006, amendement) ;
  - une case vide « Remarques », imprimable.
- **Fin** : un bloc « Accord » à remplir. Organisation, type (mosquée ou pompe funèbre), fonction de la personne qui relit (pas son nom), date, et « étapes relues : toutes / les étapes … ».
- **FR seulement** : les traductions sont commandées après la relecture (milestones, chemin critique). Aucune ligne NL, AR ou TR.
- **Forme** :
  - CSS dans la page, pensée pour l'impression A4 ;
  - police de 12 pt au moins, contraste élevé, titres hiérarchisés (`h1`, `h2`), `lang="fr"` ;
  - aucun script, aucune ressource externe (police, image, feuille de style) ;
  - tout texte échappé en HTML.

### D.4 Procédure (décrite en tête de `content/CHANGELOG.md`, par le lead)

1. Générer la page, l'envoyer au partenaire par email.
2. À réception de l'accord : ajouter une séance dans `reviewers` (organisation, type, date, `name_public` selon son accord écrit), et la citer dans le `reviewed_by` de chaque étape relue.
3. Écrire une entrée dans `content/CHANGELOG.md` avec l'empreinte de la version relue.
4. `validateContent` refuse ensuite toute modification d'une étape relue sans nouvelle séance (M2-11).

### D.5 Tests

- Avec une checklist d'essai qui contient `<script>alert(1)</script>` dans un détail : la sortie contient le texte échappé, et aucune balise `<script>`.
- Chaque identifiant d'étape et chaque URL de source figurent dans la page.
- Aucun texte NL, AR ou TR (marqueurs placés dans la checklist d'essai) ; aucun nom de relecteur quand `name_public` est faux, le nom quand il est vrai.
- La page contient l'empreinte SHA-256 du fichier, et aucune URL `http` vers une ressource externe (`<link`, `src=`).
- Codes de sortie : 0 ; 1 si le contenu est invalide (et aucun fichier écrit) ; 2 pour un argument inconnu.
- Lancée sur le vrai `content/` : une page pour `bxl-inhumation`, sans erreur.

## Hors périmètre

- Les fiches des cimetières de Forest et d'Etterbeek elles-mêmes : tâche de `content-researcher` (sources officielles, règles flamandes, `verified_at`).
- Un suivi des relectures dans l'admin : V2.
- Les checklists de rapatriement (M1-02) : `content-researcher`, dans le même sprint.
