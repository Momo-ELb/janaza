# Janaza BE — guide pour Claude Code

App Android native qui guide une famille musulmane en Belgique après un décès. Projet repris de zéro le 24/12/2026 : l'ancien code (branches `sprint-2` et `sprint-3`) ne sert ni de base ni de modèle.

Lire aussi `docs/MILESTONES.md` (périmètre et règles S1 à S11) et `docs/CONTENU.md` (d'où viennent les textes).

## Pour qui

Une personne sous le choc, souvent la nuit, parfois avec une vue fatiguée. Une seule chose à faire par écran, de grands boutons, peu de texte.

## Règles du produit

- **Rien ne sort du téléphone** sans un geste de la personne : la liste qu'elle envoie, ou les rapports de panne si elle les active. Pas de compte, pas de suivi, rien dans la sauvegarde Google.
- **Jamais le nom de la personne décédée.** L'app ne le demande pas. Un prénom sert seulement à dire qui s'occupe d'une étape.
- **Neutralité.** Aucune entreprise recommandée, aucun prix, aucun avis. Les questions religieuses renvoient à l'imam.
- **Honnêteté.** Chaque étape cite ses sources ou se présente comme un « conseil pratique ». Un contact sans source officielle récente porte la mention « À confirmer ».
- **Un appel se prépare, il ne part pas seul** : `ACTION_DIAL`, jamais `ACTION_CALL`.
- Pas de publicité, de félicitations, de score ni de pourcentage.

## Règles techniques

- Kotlin, Jetpack Compose, MVVM avec Hilt, AGP 9.5.x, R8 en release.
- `domain` ne dépend ni d'Android ni de Compose. `data` lit et écrit. `ui` affiche : un `ViewModel` et un écran sans état par fonction.
- Textes d'interface dans `res/values`, `values-nl` et `values-en`, jamais en dur. Le français est la langue de repli.
- Langues suivantes : turc et arabe, puis russe, espagnol et italien. La mise en page se retourne déjà pour l'arabe ; ne jamais écrire `left` ou `right`.
- Rien sous 16 sp. Zones à toucher de 48 dp au moins. Contraste de 7:1 pour tout texte (`ThemeContrastTest`).
- Pas de nouvelle permission sans décision écrite dans `docs/MILESTONES.md`.
- Commentaires en français, identifiants et messages de commit en anglais (Conventional Commits).

## Tests, à garder verts

| Dossier | Vérifie |
| --- | --- |
| `test/…/domain` | Règles du guide, recherche, partage |
| `test/…/data` | Vrai contenu JSON (45 situations) et vrai stockage |
| `test/…/ui` | ViewModels, contraste, captures des écrans |
| `test/…/spec` | Règles S1 à S11 dans l'app complète, accessibilité |
| `androidTest/…/e2e` | Parcours sur émulateur (version debug) |
| `.github/scripts/release_smoke.py` | Parcours court sur l'APK de release, après R8 |

Chaque fonctionnalité arrive avec ses tests et sa règle dans `docs/MILESTONES.md`. Robolectric se bloque sur un champ de texte dans une boîte de dialogue : tester ce cas sur émulateur.

SonarQube bloque la CI pour tout bug, vulnérabilité ou point de sécurité absent de `.github/sonar-accept.txt`.

## Méthode

1. Un milestone à la fois. Maquettes dans Claude Design avant le code.
2. Code et tests sur une branche, CI verte, puis `main`.
3. Regarder les captures (artefact `rapports`) après tout changement d'écran : clair, sombre, 200 %, droite à gauche, néerlandais.
4. Publication sur Google Play, après relecture du contenu.

Le dépôt est public : aucune adresse personnelle, aucun nom de proche, aucun secret dans les fichiers ni dans les messages de commit.
