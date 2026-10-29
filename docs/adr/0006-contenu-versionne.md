# ADR 0006 — Contenu versionné dans le repo : checklists, cimetières et consulats en YAML

- **Statut** : acceptée (décision du 2026-10-28)
- **Date** : 2026-10-28
- **Exigences liées** : A1, A2, A4, B1, B4, E2, F1, F2, F3, N4, N10, N11, section 7 du plan (contenu des checklists), section 8 (couche « Contenu »), section 13, ADR 0003, ADR 0004 de StageKamp

## Contexte

Le plan veut des checklists en YAML versionnées dans le repo, validées par un schéma en CI, importées à chaque déploiement et **jamais éditées directement en base** (section 7). Les règles qu'elles encodent doivent porter leur région, leur source et leur date de vérification. Une règle non revérifiée depuis 180 jours s'affiche avec un avertissement (N10). Une checklist doit être relue par au moins une pompe funèbre et une mosquée partenaires avant publication, et l'app indique qui l'a relue (N11).

Pour les fiches (cimetières, mosquées, pompes funèbres, consulats), le plan prévoyait une saisie dans le back-office (F2). Mais les cimetières et les consulats sont saisis dès M1, avant que le back-office existe (sprint 4). Les décisions du 2026-10-28 (section 14 du plan) les placent donc dans `/content`.

StageKamp a déjà validé ce mode de travail : données dans git, revue par le diff, import rejouable (ADR 0004 de StageKamp).

## Décision

1. **Une source de vérité par type de donnée** :

   | Donnée | Où | Saisie et revue |
   | --- | --- | --- |
   | Checklists (région × destination) | `content/checklists/<région>-<destination>.yaml` (`bxl-inhumation`, `bxl-rapatriement-ma`…) | Pull request, relecture des partenaires (N11) |
   | Cimetières | `content/directory/cemeteries/<clé>.yaml` | Pull request |
   | Consulats et autorités (et les communes ou l'intercommunale quand elles sont gestionnaires) | `content/directory/consulates/<clé>.yaml`, `content/directory/authorities/<clé>.yaml` | Pull request |
   | Mosquées et pompes funèbres | Base de données, via le back-office (M2-27) | Vérification par l'équipe, `verified_at` et `verified_by` (E2) |

   Les mosquées et les pompes funèbres sont en base parce que ce sont des publishers, avec des comptes et une vérification manuelle (D2). Leurs fiches changent plus souvent : horaires, garde, contact.
2. **Schémas JSON** (draft 2020-12) dans `content/schema/`, un par type, versionnés (`checklist.v1.schema.json`…). Un changement incompatible crée une v2 et migre les fichiers dans la même pull request.
3. **Ce que porte chaque règle** :
   - `region` ;
   - `source` : une URL officielle, ou l'organisation, la fonction et le mode de contact (« intercommunale, service clientèle, appel »). **Jamais le nom d'une personne** dans `/content` ;
   - `verified_at`.

   Pour une checklist, chaque étape a aussi :
   - un identifiant stable, jamais réutilisé, auquel se rattachent l'état local et les partages (ADR 0003) ;
   - le moment, qui, où, les documents, le coût indicatif et la durée (A2).

   Les textes sont dans les quatre langues, avec leur statut de traduction (ADR 0008).
4. **Relecture et publication** (N11).
   - Chaque checklist a un statut de fichier : `draft`, `in_review` ou `published`.
   - Le statut `published` exige `reviewed_by` (au moins une organisation de type `FUNERAL_HOME` et une de type `MOSQUE`) et `reviewed_at`. Le schéma l'impose avec deux clauses `contains`.
   - Les partenaires ne travaillent pas sur GitHub. On leur envoie une version lisible (page HTML ou PDF générée depuis le YAML). Leur accord est noté par l'équipe dans `reviewed_by` et dans `content/CHANGELOG.md`.
   - L'app affiche « Relu par … le … ».
5. **Validation en CI** par `./gradlew validateContent` (M2-11, job de M2-07). Elle vérifie :
   - le schéma ;
   - des règles que le schéma ne sait pas dire :
     - clés uniques, et identifiants d'étapes stables d'une version à l'autre (une étape supprimée ne peut pas être réutilisée) ;
     - références existantes (commune REFNIS, cimetière cité dans une checklist) ;
     - URL en `https` ;
     - statuts de traduction (ADR 0008) ;
     - un contrôle heuristique contre les données personnelles : numéros de portable belges (`+32 4…`), emails de la forme `prénom.nom@`.
6. **Import au déploiement, idempotent et versionné** (M2-12).
   - Le contenu est copié dans l'image du backend au build. Au démarrage, l'import compare l'empreinte SHA-256 de chaque fichier à celle de la dernière importation (table `content_import` : fichier, empreinte, révision, commit git, date, résultat).
   - Un fichier inchangé est ignoré. Un fichier modifié est réimporté par clé naturelle et reçoit la révision suivante.
   - Un fichier supprimé marque sa ligne `withdrawn_at`, sans la supprimer, car des annonces peuvent la référencer.
   - **Le repo fait foi**, y compris lors d'un rollback : l'image précédente réimporte son propre contenu.
   - En production, seules les checklists `published` sont servies. En staging, les brouillons le sont aussi, avec un bandeau.
7. **Jamais d'édition en base.** L'API n'a aucun endpoint d'écriture pour les checklists, les cimetières et les consulats. Le back-office montre l'état des imports en lecture seule (M2-28). Un test de contrat sur le document OpenAPI vérifie qu'aucune route d'écriture n'existe pour ces ressources.
8. **Fraîcheur** (N10, E2).
   - L'avertissement des 180 jours se calcule à la lecture, en date de Bruxelles, à partir de `verified_at`. L'app le recalcule aussi hors ligne, avec la date du téléphone.
   - Le rappel interne des 90 jours (E2) s'affiche dans le tableau de bord de l'admin (F4) :
     - pour les fiches YAML, il devient une tâche de revérification pour `content-researcher` ;
     - pour les mosquées et les pompes funèbres, il s'appuie sur leur `verified_at` en base.
9. **`content/CHANGELOG.md`** reçoit les décisions de contenu (section 13 du plan) : formulation d'une règle, source, changement, relecteur ou « non relu ». Une entrée par changement de checklist ou de fiche.
10. **Le site public lit les mêmes fichiers** pour générer les pages cimetières (ADR 0005). Il n'y a pas de deuxième source.

## Alternatives considérées

- **Tout saisir dans le back-office** (plan, F1 et F2) : pas d'outil avant le sprint 4, alors que les cimetières sont saisis dès M1. Un CMS de checklists à construire (F1). Aucun diff relisible ni historique.
- **Mosquées et pompes funèbres aussi en YAML** : elles sont liées à des comptes, à une vérification et à des annonces en base. Deux sources pour une même organisation finiraient par diverger.
- **Une ligne par langue** (plan, entité Checklist) : quatre fichiers à garder synchronisés, alors qu'une étape doit avoir le même identifiant, la même source et la même date dans toutes les langues.
- **Import par une commande lancée à la main** : un oubli laisserait la base en retard sur le repo. Au démarrage, le contenu suit toujours l'image déployée.

## Conséquences

- **Avantages** :
  - Une règle a un historique complet : qui l'a écrite, sur quelle source, qui l'a relue (git et `content/CHANGELOG.md`).
  - Les tests de sélection des checklists (couverture de 100 %) utilisent les vrais fichiers.
  - Le mobile met son cache hors ligne à jour en comparant la révision (N4).
- **Inconvénients** :
  - Corriger une condition de cimetière demande une pull request puis un déploiement, et les déploiements ne se font qu'en journée (N13). Une erreur signalée la nuit attend donc le lendemain. Un signalement (B6) reste visible par l'équipe tout de suite.
  - La relecture par les partenaires passe par un export et une saisie manuelle de leur accord. Le statut `published` dépend de la rigueur de l'équipe.
  - Le schéma et le code d'import peuvent diverger. Un test compare les propriétés requises du schéma aux classes Kotlin, comme dans StageKamp (ADR 0009 de StageKamp).

## Amendement du 2026-10-29 (schémas v1 et specs M2-11 et M2-12)

Les schémas v1 (`content/schema/`) et les specs `docs/specs/M2-11-validation-contenu.md` et `M2-12-import-et-checklists.md` précisent la décision. Ils ont été vérifiés le 2026-10-29 (ajv en mode strict, migrations sur `postgis/postgis:18-3.6`).

1. **Fichiers de schéma** (point 2) : des noms sans version (`checklist.schema.json`, `cemetery.schema.json`, `consulate.schema.json`, `authority.schema.json`) et les types partagés dans `common.schema.json`. La version est dans le `$id` (`https://janaza.invalid/content/schema/v1/…`, domaine jamais téléchargé). Une v2 remplace les fichiers dans la pull request qui migre le contenu : une seule version existe à la fois. Les autorités gardent leur dossier et leur schéma.
2. **Énumérations** : écrites dans le YAML comme dans l'API (`BRUSSELS`, `BURIAL_BE`, `WITHIN_24H`), y compris le statut de fichier, qui devient `DRAFT`, `IN_REVIEW`, `PUBLISHED`. Seuls les statuts de traduction de l'ADR 0008 restent en minuscules. Ancres, alias et clés de fusion YAML sont refusés.
3. **Relecture par étape** (point 4, N11) : `reviewers` liste les séances de relecture des partenaires, en ajout seul ; chaque étape et le résumé citent les séances qui les ont relus (`reviewed_by`). `PUBLISHED` exige que chaque étape et le résumé soient relus par au moins une pompe funèbre et une mosquée. En CI, une étape dont le contenu relu change sans nouvelle séance de relecture est refusée, et un identifiant d'étape supprimé va dans `retired_step_ids` et ne revient jamais (M2-11, section 5).
4. **Comparatif « pas encore décidé »** (A6) : chaque checklist de destination porte un `summary` (délais, coût, documents, qui peut assister), sourcé et relu comme ses étapes. Le fichier `UNDECIDED` contient les étapes communes ; l'API compose le comparatif à la lecture à partir des summaries des checklists servables de la région, dans un ordre fixe, sans recommandation.
5. **« À vérifier »** (point 3, N10) : une règle peut porter `to_verify.ask`, l'interlocuteur à qui demander, sous la forme d'une cible d'appel (commune, consulat, gestionnaire…). C'est actionnable dans l'app et sans texte à traduire. Pour un cimetière, une condition `UNKNOWN` signifie « à demander au gestionnaire ».
6. **Import** (point 6) : le contenu est embarqué dans le jar (`processResources`), et le contexte de build de l'image devient la racine du dépôt. L'import tourne au démarrage, avant que la sonde de disponibilité passe à `UP`. Il est tout ou rien : si un seul fichier est invalide, rien n'est appliqué, une ligne `REJECTED` est écrite, une erreur est journalisée, et **le backend démarre avec le contenu précédent**. La CI a déjà validé le même contenu avec le même code ; un échec ici est une anomalie à corriger, pas une raison d'arrêter le job horaire de purge ni la diffusion des annonces.
7. **Traductions** : seules les traductions `relu` sont servies, dans tous les environnements ; une traduction `a_relire` retombe sur le FR, comme une `a_traduire`. Chaque texte servi indique sa langue réelle.
8. **Fraîcheur** (point 8) : `validateContent` avertit, sans échouer, pour les fiches et les règles YAML vérifiées depuis plus de 90 jours (rappel E2 pour `content-researcher`) ou plus de 180 jours. Les deux seuils sont définis une seule fois, dans le paquet de règles du backend.
9. **Cache** : les routes publiques de contenu renvoient un `ETag` et `Cache-Control: no-cache`, et répondent 304 quand rien n'a changé. L'app met ainsi son cache hors ligne à jour sans tout retélécharger.

**Alternatives écartées** :
- un import qui empêche le démarrage au premier fichier invalide : il arrêterait aussi la purge des noms et la diffusion des annonces ;
- un statut de relecture par fichier seulement : une correction d'une étape obligerait à faire relire toute la checklist, et une modification après relecture ne se verrait pas ;
- le comparatif écrit dans le fichier `UNDECIDED` : les délais et les coûts y seraient recopiés, et finiraient par diverger des checklists qu'ils résument.

## Amendement du 2026-10-29 (décision du fondateur) : brouillons pendant la bêta fermée

Le point 6 réservait les brouillons au staging. Pendant la **bêta fermée** (22 mars – 14 mai 2027), l'environnement de production peut servir les checklists `DRAFT` et `IN_REVIEW` (`JANAZA_CONTENT_SERVE_DRAFTS=true`), si la relecture N11 n'est pas terminée à temps. L'API renvoie déjà le statut de la checklist ; l'app affiche alors un bandeau « Version en cours de relecture — vérifiez auprès de votre pompe funèbre » sur toute checklist dont le statut n'est pas `PUBLISHED`, quel que soit l'environnement.

Le lancement public exige `JANAZA_CONTENT_SERVE_DRAFTS=false` et des checklists `PUBLISHED`. Une vérification de la liste de lancement (M3-14) le contrôle.

## Amendement du 2026-10-29 (revue tech-lead) : relecteurs nommés avec leur accord

Chaque relecteur d'une checklist porte `name_public` (`false` par défaut). Son nom n'est servi que s'il a donné son accord écrit ; sinon l'app affiche « Relu par une mosquée et une pompe funèbre partenaires ». La règle d'ajout seul des relecteurs autorise le passage de `name_public` de `false` à `true` (accord donné) et de `true` à `false` (accord retiré). L'import compare aussi une version du format d'import et l'empreinte des schémas, pour qu'un changement de correspondance atteigne les lignes existantes.
