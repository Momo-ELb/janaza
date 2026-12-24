# Contenu du guide

Les textes viennent de recherches faites le 24/12/2026. **Personne ne les a encore relus.** Avant toute publication, il faut l'avis d'une pompe funèbre et d'une mosquée.

## Où il se trouve

- `app/src/main/assets/content/guide.json` : étapes, documents, sources.
- `app/src/main/assets/content/contacts.json` : numéros et adresses.

Chaque texte existe en `fr`, `nl` et `en`. `when` limite une étape ou une phrase à un lieu de décès, une région ou un pays d'enterrement. Une étape a des `sources`, ou `practicalAdvice: true` quand il s'agit de bon sens sans règle officielle.

Après une modification, changer `verifiedOn` et lancer `./gradlew testDebugUnitTest`. `EmbeddedContentTest` vérifie les 45 situations possibles, les trois langues, les références, les liens et les numéros. Six mois après `verifiedOn`, l'app demande aux familles de vérifier par téléphone.

## À confirmer en priorité

| Point | Pourquoi |
| --- | --- |
| Consulat du Maroc : numéros, adresses, liste des documents | Le site consulat.ma refuse la lecture automatique. Le numéro central +32 2 210 90 40 vient d'un annuaire non officiel |
| Consulat de Turquie : liste des documents | La liste citée est celle du consulat de Houston. Les numéros viennent du ministère turc |
| Cimetières marqués « À confirmer » | Adresses tirées de l'annuaire de l'Exécutif des Musulmans et de Wikipédia. Aucun numéro affiché |
| Délai de 24 heures en Wallonie | Lu dans le règlement de Tubize, qui cite l'article L1232-17bis. À relire dans le Code wallon |
| Délai de 24 heures à Bruxelles | La page be.brussels ne dit pas s'il existe des exceptions |
| Linceul sans cercueil à Bruxelles | Lu dans une brochure flamande de 2021 |
| Document de transport vers l'étranger | Texte volontairement général. La pompe funèbre doit préciser qui le délivre dans chaque région |
| Congé de deuil | Texte volontairement général, sans nombre de jours |

## Sources lues

belgium.be, be.brussels, vlaanderen.be, wikifin.be, notaire.be, Wallex, ministère turc des Affaires étrangères, SPF Affaires étrangères, Agentschap Integratie en Inburgering, cmb.brussels. Les adresses exactes sont dans `guide.json`.

Les pages wallonie.be et l'annuaire de l'Exécutif des Musulmans n'ont été lus qu'en extrait, par un moteur de recherche.
