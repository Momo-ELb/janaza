# ADR 0008 — Traductions et RTL : FR source, statut par clé, AR et TR seulement par des humains, RTL testé en `ar-XB`

- **Statut** : acceptée (décision du 2026-10-28)
- **Date** : 2026-10-28
- **Exigences liées** : A4, N2, N3, N12, section 13 du plan (règle 7), ADR 0005, ADR 0006

## Contexte

L'UI et le contenu existent en FR, NL, AR et TR dès le lancement du 31 mai 2027 (décision du fondateur du 2026-10-28). N3 exige :
- un support RTL complet pour l'arabe ;
- des textes NL et TR qui ne sont pas des traductions automatiques du FR, mais des textes relus par des locuteurs natifs.

La règle 7 de la section 13 du plan va plus loin : Claude Code n'écrit jamais l'UI en arabe ni en turc. Il produit le FR, marque les clés à traduire, et des relecteurs humains fournissent les traductions, avec un statut par fichier de ressources.

La traduction humaine coûte environ 4 000 € et ne commence qu'une fois le FR figé, en janvier (chemin critique de `docs/milestones/M0-M3.md`). Jusque-là, le RTL doit se tester sans texte arabe. Le plan (section 12) classe « Compose Multiplatform et RTL » comme un risque moyen, avec un spike dès M2 (M3-02).

## Décision

1. **Le FR est la langue source**, écrite par Claude Code et relue par le fondateur. Les checklists sont en plus relues par les partenaires (N11, ADR 0006). Toute clé existe d'abord en FR.
2. **Qui écrit quoi** :
   - **NL** : Claude Code peut proposer un brouillon, toujours au statut `a_relire`. Il devient `relu` après la relecture d'un locuteur natif.
   - **AR et TR** : Claude Code crée seulement la clé, au statut `a_traduire`. Il n'écrit **jamais** de texte arabe ou turc, ni dans les ressources, ni dans le contenu, ni dans les tests. Les textes viennent de traducteurs ou de relecteurs natifs, et le fondateur les importe.
   - Aucune traduction automatique, dans aucune langue.
3. **Statut suivi par clé et par langue** : `a_traduire` (aucun texte), `a_relire` (texte non relu par un natif) ou `relu` (avec relecteur et date).
   - **UI** : un fichier `translations.yaml` par module (`mobile/shared`, `web-admin`, `web-public`) porte, pour chaque clé et chaque langue autre que le FR :
     - le statut ;
     - le brouillon éventuel, tant qu'il est `a_relire` ;
     - l'empreinte du texte FR dont la traduction part.

     Les fichiers de ressources de chaque plateforme ne reçoivent que les textes `relu` :
     - `composeResources/values-*/strings.xml` pour Compose Multiplatform ;
     - les catalogues d'Angular ;
     - les fichiers JSON d'Astro.
   - **Contenu** : dans les YAML de `/content`, chaque texte porte ses quatre langues, chacune avec son statut, sur le même principe (ADR 0006).
   - **Langue manquante** : à l'exécution, une langue sans texte `relu` retombe sur le FR, isolé dans le sens de lecture (point 6).
4. **Contrôles de CI** (job de M2-07, à compléter quand chaque module arrive) :
   - chaque clé FR a une entrée de statut dans chaque langue ;
   - une clé `a_traduire` n'a aucun texte, et une clé `relu` a un texte, un relecteur et une date ;
   - si le texte FR change, l'empreinte ne correspond plus. La CI échoue tant que la traduction n'est pas repassée à `a_relire` ;
   - **un commit qui ajoute ou modifie un texte AR ou TR ne doit pas porter le trailer `Co-Authored-By: Claude`**. Seuls des commits humains, ceux de l'import des traductions, touchent à ces textes.
5. **Barrière de lancement** : la version publique exige le statut `relu` dans les quatre langues pour le parcours des 72 heures, les annonces, les notifications, les emails de repli et les textes légaux. La bêta fermée peut sortir avec le repli FR.
6. **RTL** :
   - **Directions** : uniquement `start` et `end`, jamais `left` et `right`.
     - En Compose : `padding(start = …)`, `Alignment.Start`, `TextAlign.Start`, et les icônes `Icons.AutoMirrored` pour tout ce qui indique une direction. Une règle detekt ou un contrôle de CI refuse `Left`, `Right` et `Absolute` dans le code d'UI.
     - En CSS : uniquement des propriétés logiques (`margin-inline-start`, `text-align: start`…), imposées par `stylelint-use-logical`. Le `dir` de `<html>` suit la langue.
   - **Isolation bidirectionnelle** : les numéros de téléphone, heures, URL et noms en alphabet latin insérés dans un texte arabe sont isolés : caractères FSI et PDI en Compose, `<bdi>` ou `dir="ltr"` sur le web. Un numéro de téléphone s'affiche toujours de gauche à droite.
   - **Chiffres** : chiffres latins (0–9) dans toutes les langues, pour les heures, les dates et les numéros à composer. C'est l'usage au Maroc et en Belgique. Les relecteurs arabes le confirment.
   - **Polices** : une police arabe libre, embarquée dans l'app et servie par le VPS pour le web (jamais par un CDN tiers, ADR 0005), lisible à grande taille (N2).
   - **Majuscules** : aucune mise en majuscules automatique dans l'UI. Le turc distingue i/İ et ı/I, et l'arabe n'a pas de majuscules.
   - **Langue de l'app** : elle se choisit dans l'app, indépendamment de celle du téléphone. Une mère arabophone peut utiliser le téléphone en français d'un proche. On utilise l'API de langue par app d'Android, avec le repli AndroidX sous Android 13.
7. **Tests RTL avec la pseudo-locale `ar-XB`**, sans écrire d'arabe.
   - Les builds de debug activent les pseudo-locales `en-XA` (accents et textes allongés) et `ar-XB` (texte inversé, mise en page de droite à gauche).
   - **Tests de capture d'écran** avec Roborazzi (`docs/VERSIONS.md`) sur les écrans des 72 heures et des annonces. Chaque écran est capturé en FR, en `ar-XB` (direction RTL) et avec une police à 200 % (M3-12). Les images de référence sont versionnées, et la CI échoue sur une différence.
   - **Essai manuel** sur appareil, en `ar-XB` et avec l'option développeur « Forcer la mise en page de droite à gauche », à chaque écran des 72 heures.
   - **Limite connue, à vérifier dans le spike M3-02** : la pseudo-localisation d'Android transforme les ressources Android (`res/values`). D'après des sources communautaires, elle ne s'applique pas aux ressources de Compose Multiplatform (`composeResources`). En `ar-XB`, la mise en page s'inverserait donc, mais les textes resteraient en FR.
     - Si le spike le confirme, les tests utilisent un fournisseur de textes réservé aux tests. Il transforme le FR comme le ferait `ar-XB` (inversion, marques RTL, allongement), et la direction RTL est imposée.
     - Les ressources restent dans `composeResources`, pour garder le code partagé avec iOS (M5).

## Alternatives considérées

- **Traduction automatique de l'AR et du TR, puis relecture** : contraire à N3 et à la règle 7. Une erreur de traduction dans une démarche funéraire ou religieuse est grave, et un relecteur relit moins bien un texte déjà écrit.
- **Statut par fichier plutôt que par clé** (lecture littérale de la règle 7) : un seul texte FR modifié rendrait tout le fichier « à relire ». On ne saurait plus quelles clés envoyer aux traducteurs.
- **Un catalogue central unique, avec génération des ressources de chaque plateforme** : une seule exportation pour les traducteurs. Mais il faut un générateur pour trois formats et un build de plus à maintenir. Le fichier de statut par module donne le même suivi avec moins d'outillage. À reconsidérer si les doublons entre modules deviennent nombreux.
- **Tester le RTL avec de vrais textes arabes écrits par Claude Code** : interdit par la règle 7.
- **Ressources Android natives (`res/values`) plutôt que `composeResources`** : la pseudo-localisation fonctionnerait directement, mais les textes ne seraient plus partagés avec iOS en M5.

## Conséquences

- **Avantages** :
  - Aucun texte arabe ou turc écrit par une IA ne peut entrer dans une version publiée sans qu'un humain l'ait fourni. La CI le vérifie.
  - On sait à tout moment quelles clés envoyer aux traducteurs et lesquelles sont à revoir après un changement du FR.
  - Le RTL est testé dès le sprint 2, des mois avant l'arrivée des traductions.
- **Inconvénients** :
  - Les tests en `ar-XB` ne voient pas les vrais problèmes de l'arabe : longueur réelle des mots, ligatures, hauteur de ligne. Une passe manuelle avec les textes arabes reçus est prévue en mars, pendant la marge de `docs/milestones/M0-M3.md`, avant la bêta.
  - Le contrôle du trailer `Co-Authored-By` suppose que tout commit écrit avec Claude Code porte ce trailer. C'est la convention du projet, pas une garantie technique.
  - Les fichiers `translations.yaml` et les ressources peuvent diverger si l'import des traductions est fait à la main. Le script d'import et la CI sont là pour l'éviter.
  - Le repli FR pendant la bêta montre du français à des familles arabophones ou turcophones. C'est accepté pour la bêta fermée, et refusé pour le lancement.

## Amendement du 2026-10-29 (schémas de contenu v1, M2-11)

1. **Noms propres** : le nom officiel d'une organisation ou d'un lieu (mosquée, pompe funèbre, commune, consulat, cimetière, partenaire relecteur) n'est pas un texte à traduire. Il est saisi en FR, et en NL quand un nom officiel néerlandais existe. Il s'affiche tel quel dans les quatre langues, isolé dans le sens de lecture (point 6). Il en va de même pour les adresses et les libellés de source, qui sont des citations.
2. **Empreinte du FR** (point 3) : `fr_hash` = les 16 premiers caractères hexadécimaux du SHA-256 des octets UTF-8 du texte FR. `validateContent` donne l'empreinte attendue quand elle ne correspond plus.
3. **Relecteur d'une traduction** : une organisation ou une fonction (« traducteur natif NL, agence X »), jamais le nom d'une personne, comme toute source de `/content` (ADR 0006, point 3).
4. **Contrôle des textes AR et TR** (point 4) : pour le contenu, il est fait par `infra/ci/check-ar-tr-authors.sh` dans le workflow `content.yml`. Il compare, pour chaque commit qui porte le trailer `Co-Authored-By: Claude`, les textes `ar` et `tr` avant et après ce commit. Un tel commit peut créer une clé `a_traduire`, changer un statut ou une empreinte, ou retirer un texte ; il ne peut ni ajouter ni modifier un texte arabe ou turc.

## Amendement du 2026-10-30 : statut « relu » réservé aux humains

Le point 4 de l'amendement du 2026-10-29 laissait un commit co-écrit par Claude « changer un statut ». Désormais, un commit qui porte la mention `Co-Authored-By: Claude` ne peut faire passer aucune traduction AR ou TR à `relu`, ni modifier son relecteur, sa date ou son empreinte, ni dans `content/` ni dans `mobile/`. Seul un commit sans cette mention, fait par un humain, enregistre une relecture. `infra/ci/check-ar-tr-authors.sh` (règle REVIEWED) l'applique aux deux arbres, en plus des règles TEXT et SCRIPT : aucun texte AR ou TR ajouté, aucun caractère d'écriture arabe ajouté, même échappé.
