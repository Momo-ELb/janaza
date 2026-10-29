# Changelog du contenu

Décisions de contenu : comment une règle est formulée, d'où elle vient, qui l'a relue et quand. Une entrée par changement de checklist ou de fiche (cimetière, consulat).

Format d'une entrée : date, fichier, étape ou fiche concernée, changement, source, relecteur (organisation) ou « non relu ».

## [Non publié]

- 2026-10-28 : création du dossier `content/`. Aucune checklist n'est encore rédigée.

### 2026-10-29 — M1-01 et M1-04 (content-researcher), schéma v1, tout « non relu »

Sources vérifiées le 2026-10-29, sauf mention contraire. Aucune traduction : NL, AR et TR au statut `a_traduire`. Aucun nom de personne, aucun numéro mobile.

**Checklist**

- 2026-10-29 : `content/checklists/bxl-inhumation.yaml`, création, statut `DRAFT`, `reviewers: []`. 15 étapes : 3 « maintenant », 6 « dans les 24 h », 3 « dans les 72 h », 3 « après ». Résumé A6 sourcé. Sources : Justel (ordonnance du 29/11/2018, arrêté du 20/12/2018, ancien Code civil, art. 55), be.brussels, Bruxelles Pouvoirs Locaux, pages officielles des communes, site et règlement de l'Intercommunale d'inhumation, consulat.ma et konsolosluk.gov.tr (2026-10-28), règlement du fonds de la Fondation Diyanet de Belgique. Non relu. Décisions :
  - Contradictions gardées des deux côtés, avec `to_verify` : délai minimum de 24 heures (be.brussels contre BPL), qui déclare le décès (be.brussels, Code civil et communes divergent), recours obligatoire ou non à une pompe funèbre (Uccle contre Schaerbeek). Aucun côté n'est choisi.
  - `duration` omis partout : aucune source ne publie de durée. À compléter après les entretiens avec les pompes funèbres.
  - L'étape « fonds funéraire ou assurance » est placée « maintenant », avant le choix de la pompe funèbre. Un fonds publie qu'il refuse son aide si des démarches sont faites sans lui. Le règlement du fonds Diyanet est cité comme exemple publié, sans recommandation.
  - Toilette (ghusl), linceul et cercueil sont regroupés en une étape. Elle donne les règles légales et renvoie les questions de rite à la mosquée (N12). Le linceul est `to_verify` auprès du cimetière, sauf à l'intercommunale où son règlement le prévoit.
  - La prière renvoie à la mosquée choisie (`to_verify: MOSQUE`) : aucune règle n'est publiée.
  - Ajouts à valider par le lead :
    - étape « si personne ne peut payer les funérailles » (art. 17) ;
    - deux étapes « après » sur l'enregistrement du décès au consulat, pour la nationalité marocaine ou turque (« documents consulaires » de A2).
  - Le tarif « 3 corps » d'Anderlecht n'est pas repris dans la checklist : la commune ne dit pas qu'il vaut pour sa pelouse multiconfessionnelle. L'exemple de prix vient de l'intercommunale, qui publie le tarif de sa parcelle.

**Cimetières**

- 2026-10-29 : `content/directory/cemeteries/cimetiere-multiconfessionnel-intercommunale.yaml`, création, `EXISTING`. Sources : site, règlement du 15/09/2025 et rapport d'activité 2025 de l'Intercommunale d'inhumation, page de Schaerbeek. Non relu. Décisions :
  - `residents: OPEN` (tarif majoré de 80 % hors communes associées) ;
  - `concession: REQUIRED`, 25 ou 50 ans ;
  - `shroud: ALLOWED` (art. 14 et 15) ;
  - `orientation: UNKNOWN`. Le règlement dit « orienté dans le respect de la confession du défunt » sans nommer la qibla : la phrase est citée sans interprétation (N12).
  - L'inventaire M0-01 disait « aucun contact public » : le site cmb.brussels le corrige.
- 2026-10-29 : `content/directory/cemeteries/cimetiere-vogelenzang-anderlecht.yaml`, création, `EXISTING`. Source : anderlecht.be. Non relu. Décisions :
  - toutes les conditions restent `UNKNOWN`, car les règlements du cimetière sont toujours en 404 ;
  - la concession « 3 corps » publiée est citée en note mais pas encodée dans `conditions.concession`, car la page ne la rattache pas à la pelouse ;
  - l'astérisque « remboursé » du cautionnement manque pour la durée de 30 ans.
- 2026-10-29 : `content/directory/cemeteries/extension-cimetiere-multiconfessionnel-intercommunale.yaml`, création, `PLANNED`. Source : communiqué régional du 23/09/2026 (cession de trois parcelles par Schaerbeek). Non relu. Décisions :
  - Pas de fiche pour les 14 dossiers de l'appel à projets régional : sites, places et financement non publiés.
  - Pas de fiche pour Forest (Alsemberg) ni Etterbeek (Wezembeek-Oppem). Leurs parcelles confessionnelles sont publiées par les communes, mais ces cimetières sont situés hors des 19 communes que le schéma v1 accepte. Ils sont décrits dans la note de la fiche de la commune. Question posée au lead.

**Autorités**

- 2026-10-29 : `content/directory/authorities/intercommunale-inhumation.yaml`, création, `INTERCOMMUNALE`. Sources : cmb.brussels (contact, tarifs, règlement), BCE, lien depuis le site de Koekelberg. Non relu. Décisions :
  - horaires du bureau : on retient de 9 h à 16 h, plage commune à la page de contact (16 h 15) et au règlement (16 h) ;
  - les deux portables réservés aux pompes funèbres ne sont pas repris.
- 2026-10-29 : 19 fiches `COMMUNE`, une par commune. Elles donnent le service où se déclare un décès, ses contacts, ses horaires quand ils sont publiés, et une note (qui déclare, rendez-vous, taxes, cimetière, appartenance à l'intercommunale).
  - Fichiers : `content/directory/authorities/commune-anderlecht.yaml`, `commune-auderghem.yaml`, `commune-berchem-sainte-agathe.yaml`, `commune-bruxelles.yaml`, `commune-etterbeek.yaml`, `commune-evere.yaml`, `commune-forest.yaml`, `commune-ganshoren.yaml`, `commune-ixelles.yaml`, `commune-jette.yaml`, `commune-koekelberg.yaml`, `commune-molenbeek-saint-jean.yaml`, `commune-saint-gilles.yaml`, `commune-saint-josse-ten-noode.yaml`, `commune-schaerbeek.yaml`, `commune-uccle.yaml`, `commune-watermael-boitsfort.yaml`, `commune-woluwe-saint-lambert.yaml`, `commune-woluwe-saint-pierre.yaml`.
  - Sources : site officiel de chaque commune ; position par UrbIS (paradigm.brussels). Non relu.
  - Noms : « Commune de … » ou « Ville de Bruxelles », et « Gemeente … » ou « Stad Brussel » avec les noms néerlandais de Statbel.
  - Les adresses de service de la forme `etat.civil@` (Evere, Ixelles, Jette, Watermael-Boitsfort, Woluwe-Saint-Pierre) et `civil.burger@` (Woluwe-Saint-Lambert) sont mises dans `confirmed_public`. Elles sont publiées par la commune sur sa page officielle ; le contrôle heuristique `prénom.nom@` les prendrait sinon pour des adresses personnelles.
  - Données non reprises :
    - les portables publiés pour des cimetières (Saint-Josse, Koekelberg, Forest) ;
    - les horaires contradictoires ou trop complexes (Ganshoren, Saint-Gilles à partir du 2 novembre) ;
    - l'e-mail de Koekelberg, que la page construit en JavaScript.

**Consulats**

- 2026-10-29 : `content/directory/consulates/consulat-general-maroc-bruxelles.yaml`, création. Source : consulat.ma, vérifié le 2026-10-28 (le site refuse les requêtes automatisées). Non relu. Décisions :
  - compétence territoriale, pièces jointes, délai et frais de l'autorisation : `to_verify` auprès du consulat ;
  - l'adresse e-mail publiée sur un domaine non gouvernemental n'est pas reprise ;
  - le numéro de rue n'est pas publié : la position est celle de la rue.
- 2026-10-29 : `content/directory/consulates/consulat-general-turquie-bruxelles.yaml`, création. Sources : page de contact du consulat (2026-10-29), konsolosluk.gov.tr (2026-10-28, traduction de travail). Non relu. Décisions :
  - le numéro de garde mobile n'est pas repris en attendant la confirmation de l'entretien M0 ;
  - `consulat.bruxelles@mfa.gov.tr` est mis dans `confirmed_public` : c'est une adresse de service publiée sur la page de contact officielle ;
  - la liste des documents est `to_verify` (traduction, frais « 10.00 » sans devise).

**Décisions du lead (2026-10-29)**

- Les trois étapes ajoutées sont gardées en brouillon, sous réserve de la relecture N11 : « si personne ne peut payer les funérailles » (art. 17), et l'enregistrement du décès au consulat pour la nationalité marocaine ou turque (« documents consulaires » de A2, utiles aussi quand l'inhumation a lieu en Belgique).
- Les adresses de service publiées par une organisation sur sa page officielle (`etat.civil@`, `civil.burger@`, `consulat.bruxelles@`) restent dans `confirmed_public` : ce sont des contacts professionnels (N7), pas des adresses personnelles.
- Les parcelles confessionnelles situées hors des 19 communes (Forest à Alsemberg, Etterbeek à Wezembeek-Oppem) attendent une évolution du schéma (commune du lieu distincte de la commune gestionnaire) et la réponse de Bruxelles Pouvoirs Locaux sur le droit applicable en Flandre.
