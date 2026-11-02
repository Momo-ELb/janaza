# Janaza BE — Plan complet pour Claude Code

> Source : PDF du 2026-10-26 (@Mohamed), transcrit le 2026-10-28. Ce document est la source de vérité du projet.

## 1. Rôle de Claude Code et contexte

Tu es le lead developer et l'architecte de **Janaza BE** (nom de travail), une app mobile qui guide les familles musulmanes de Belgique dans les 72 heures qui suivent un décès, cartographie les lieux d'inhumation adaptés, et diffuse les annonces de prières funéraires (janaza) publiées par des mosquées et pompes funèbres vérifiées. Ce document est la source de vérité du projet : copie-le dans le repo sous `docs/PLAN.md` et résume ses règles dans `CLAUDE.md`.

Contexte à garder en tête à chaque décision :

- Équipe : un seul développeur (Kotlin/Android, Java/Spring, Angular), qui porte en parallèle StageKamp. Les deux projets partagent le même squelette technique (section 8) ; ne réinvente rien qui existe déjà dans l'autre repo.
- Utilisateur en état de choc : la personne qui ouvre l'app vient de perdre un proche, souvent la nuit, parfois sans parler couramment le français ou le néerlandais. Chaque écran doit être lisible en 5 secondes, en FR, NL, AR et TR.
- Sujet religieux et plural : l'app n'arbitre aucune question de rite ou de calendrier. Elle relaie ce que publient les mosquées et pompes funèbres, et cite ses sources officielles (communes, intercommunale, consulats).
- Compétence régionale : les funérailles et sépultures sont réglées par la Flandre, Bruxelles-Capitale et la Wallonie séparément. Toute règle encodée porte sa région et sa date de vérification.
- Données de défunts et de familles : minimisation stricte, consentement du proche, effacement automatique (section 6).
- Pas de monétisation avant la couverture (section 9). Aucun écran de l'app ne vend quoi que ce soit à une famille endeuillée.
- Langue du code : anglais. Langue de l'UI : FR, NL, AR, TR. Langue de la doc produit : français.

Quand une exigence est ambiguë, pose la question dans la section 14 plutôt que de deviner, puis avance sur ce qui est clair.

## 2. Le problème

Quand un musulman meurt en Belgique, sa famille doit, en moins de trois jours, prendre une dizaine de décisions dans un système fragmenté, sans aucun outil qui centralise l'information ; les annonces de prière circulent par WhatsApp et Facebook.

Faits qui fondent le projet :

- Saturation à Bruxelles : la communauté a alerté qu'il n'y aurait plus de tombes disponibles pour les musulmans à partir de juin 2025 ([Hespress](https://fr.hespress.com/377535-377535.html)). En avril 2026, le ministre bruxellois des Cultes a annoncé une cartographie des parcelles multiconfessionnelles saturées ([RTBF](https://www.rtbf.be/mot-cle/cimetieres)).
- Réponse publique en cours : l'appel à projets régional de 3 millions d'euros a récolté 14 projets communaux totalisant 16 300 places, dont cinq hectares à la Ville de Bruxelles ([BX1](https://bx1.be/?p=837041)) ; Schaerbeek a cédé trois parcelles à l'intercommunale le 22 septembre 2026 ([Région bruxelloise](https://be.brussels/fr/propos-de-la-region/extension-du-cimetiere-multiconfessionnel-une-premiere-etape-pour-eviter-la-saturation)). Dans deux ans, l'offre sera répartie entre une dizaine de communes aux règles différentes.
- Information opaque : à Anderlecht, huit inhumations sur 400 parcelles en 14 ans, parce que les familles ignorent le cimetière ou ses conditions, dont l'obligation d'acheter trois concessions même pour un seul corps ([RTBF](https://www.rtbf.be/article/huit-inhumations-sur-400-parcelles-en-14-ans-l-echec-du-cimetiere-musulman-d-anderlecht-10499652)). Seuls 5 cimetières bruxellois ont un carré musulman ([ULiège](https://matheo.uliege.be/bitstream/2268.2/9202/12/Annexes%20-%20Partie%201.pdf)).
- Règles régionales divergentes : le linceul est autorisé en Flandre depuis plus de dix ans, et interdit à Bruxelles depuis 1998 jusqu'à l'ordonnance votée en 2013 ([L'Avenir](https://www.lavenir.net/cnt/dmf20131030_00382902)) ; la Wallonie a son propre code ([UVCW](https://uvcw.be/funerailles-sepultures/focus/art-2366)).
- Rapatriement : pendant le Covid, près de 1 100 personnes ont été inhumées à Bruxelles faute de pouvoir rapatrier ([Bladi](https://www.bladi.net/inhumation-musulmans-bruxelles,87722.html)) ; la tendance à inhumer en Belgique monte avec les générations nées ici. Côté turc, le fonds funéraire de la Diyanet organise le rapatriement de façon structurée ([Memurlar](https://www.memurlar.net/haber/687371/o-vasiyet-ditib-e-emanet.html)).
- Aucun outil : la seule app connue, Salat Janaza, couvrait l'Île-de-France et n'a plus été mise à jour depuis 2019 ([fiche](https://www.bluestacks.com/campaign/fr.funssoft.apps.salatjanaza/en)). Le reste, ce sont des guides rituels génériques.

Ce que la famille vit aujourd'hui : appeler trois cousins pour savoir qui connaît une pompe funèbre, découvrir le lendemain que le cimetière de sa commune n'a pas de parcelle, et apprendre l'heure de la prière par un message transféré quatre fois.

## 3. Vision

V1 fait une promesse : « dans les 72 heures, tu sais quoi faire, où aller et à quelle heure est la prière ». V2 ajoute les familles comme utilisateurs durables (pré-arrangement, mémoire). V3 devient l'infrastructure de publication des communes, mosquées et assureurs.

### V1 — Le guide des 72 heures (Android, gratuit, 2026-11 → 2027-06)

- Parcours guidé par région (Bruxelles, Flandre, Wallonie) et par destination (inhumation en Belgique, rapatriement Maroc, Turquie, autre pays), en FR/NL/AR/TR, consultable hors ligne.
- Carte des cimetières avec parcelles musulmanes, conditions d'accès (résidents ou non, concessions, linceul), et places disponibles quand la commune ou l'intercommunale les publie.
- Annuaire vérifié : mosquées avec salle de lavage mortuaire, pompes funèbres musulmanes, consulats, numéros d'urgence.
- Annonces de janaza publiées par des comptes vérifiés (mosquées, pompes funèbres), diffusées par push aux abonnés d'une zone, effacées automatiquement.
- Périmètre initial : Bruxelles-Capitale, puis Anvers, Gand, Liège, Charleroi.
- Mesure de succès : chaque mosquée partenaire publie ses janazas dans l'app plutôt que sur WhatsApp ; la checklist est terminée par les familles qui la commencent.

### V2 — Accompagner avant et après (Android + iOS, 2027-09 → 2028-05)

- Pré-arrangement : préparer de son vivant ses volontés (inhumation ou rapatriement, mosquée, personne de confiance), partagées avec la famille.
- Dossier famille partagé : documents, rendez-vous, répartition des tâches entre proches pendant les 72 heures.
- Espace publisher self-service pour les mosquées et pompes funèbres (statistiques, modération déléguée).
- Pages publiques web pour chaque annonce (lien partageable) et chaque cimetière (SEO).

### V3 — Plateforme (2028+)

- Flux de données entrant des communes et de l'intercommunale (places disponibles, délais).
- Intégration avec les assurances rapatriement et fonds funéraires (vérifier sa couverture, déclencher le dossier).
- Extension aux autres confessions si des partenaires le demandent (parcelles multiconfessionnelles juives, orthodoxes) — à décider, pas par défaut.

Hors périmètre : commerce de cercueils ou linceuls, avis publics sur les pompes funèbres, contenu théologique au-delà des gestes pratiques, collecte de dons dans l'app en V1.

## 4. Utilisateurs et personas

Deux types d'utilisateurs dès V1 : les familles (lecture, abonnement) et les publishers vérifiés (mosquées, pompes funèbres). Les communes sont des sources de données jusqu'à V3.

| Persona | Situation | Ce qu'il attend de l'app | Priorité |
|---|---|---|---|
| Samira, 38 ans, fille du défunt | Son père meurt à 3h du matin à l'hôpital, à Molenbeek. Elle parle FR, sa mère surtout arabe. Rapatriement au Maroc ou inhumation ici : non décidé | Un ordre des choses à faire, qui appeler maintenant, les pièces à préparer, et le coût réel de chaque option | V1 |
| Mehmet, 52 ans, fils aîné | Famille turque à Gand, membre du fonds funéraire Diyanet | Vérifier ce que le fonds couvre, trouver la mosquée pour le lavage et la prière, prévenir la communauté | V1 |
| Imam ou secrétaire de mosquée | Reçoit 2 à 10 janazas par mois, prévient par WhatsApp et affiche à l'entrée | Publier l'annonce en 1 minute depuis son téléphone, toucher les fidèles du quartier, ne pas gérer de commentaires | V1 |
| Pompes funèbres musulmanes | Organise lavage, transport, documents, rapatriement | Être trouvée par les familles, publier l'heure de la prière convenue avec la mosquée | V1 |
| Gestionnaire de cimetière / intercommunale | Reçoit des appels de familles qui ignorent les conditions | Publier conditions et places disponibles une fois, ne plus répéter au téléphone | V1 (source), V3 (client) |
| Yassine, 29 ans | Ses parents vieillissent ; il veut préparer sans en parler frontalement | Comprendre les options et les coûts, enregistrer des volontés | V2 |

Hypothèse à valider en M0 : au moins 8 familles sur 10 interrogées ont dû chercher une information critique (cimetière, documents, heure de prière) par bouche-à-oreille dans les 72 heures.

## 5. Requirements fonctionnels V1 (MVP)

V1 livre six epics. L'app fonctionne sans compte pour tout ce qui concerne les familles ; seuls les publishers et les abonnés aux alertes ont un compte.

### Epic A — Les 72 heures (parcours guidé)

- A1. Au premier écran, deux questions seulement : où a eu lieu le décès (région, hôpital ou domicile) et quelle destination est envisagée (inhumation en Belgique, rapatriement Maroc, Turquie, autre, pas encore décidé). Le parcours s'adapte.
- A2. Checklist ordonnée par moment (maintenant, dans les 24 h, dans les 72 h, après) : constat et certificat médical, déclaration à la commune, lavage (ghusl) et linceul, prière, inhumation ou rapatriement, documents consulaires, assurance ou fonds funéraire. Chaque étape : qui, où, quels documents, coût indicatif, durée, source officielle et date de vérification.
- A3. Chaque étape peut être cochée, attribuée à un proche (prénom, sans compte) et partagée par lien.
- A4. Contenu en FR, NL, AR (RTL) et TR, consultable hors ligne après le premier chargement.
- A5. Un bouton « Appeler maintenant » par étape : pompes funèbres de garde, mosquée, consulat, commune, avec horaires.
- A6. Mode « pas encore décidé » : comparatif inhumation en Belgique vs rapatriement (délais, coûts, documents, qui peut assister), sans recommandation.

### Epic B — Carte et annuaire

- B1. Cimetières avec parcelles musulmanes ou multiconfessionnelles : adresse, commune gestionnaire, conditions d'accès (résidents, concessions obligatoires, durée, linceul autorisé ou non, orientation), contact, places disponibles si publiées, dernière vérification.
- B2. Mosquées : adresse, langues de prêche, salle de lavage mortuaire (oui/non), contact janaza, horaires de prière du jour (source : la mosquée elle-même).
- B3. Pompes funèbres musulmanes : zones couvertes, services (lavage, transport, rapatriement par pays), garde 24/7, contact. Pas d'avis, pas de prix affichés en V1.
- B4. Consulats et autorités : Maroc, Turquie, puis autres selon la demande ; documents exigés pour le rapatriement, horaires, contact.
- B5. Recherche par géolocalisation ou commune, filtres par type et par condition (linceul, résidents).
- B6. Signalement d'erreur en 2 taps sur chaque fiche.

### Epic C — Annonces de janaza

- C1. Seuls les comptes publishers vérifiés publient. Formulaire : nom du défunt (ou « un frère / une sœur de la communauté » si la famille ne souhaite pas le nom), mosquée, date, heure (après quelle prière), lieu d'inhumation si connu, langue de la cérémonie.
- C2. Case obligatoire « la famille consent à la publication du nom » ; sans elle, l'annonce est anonymisée.
- C3. Diffusion : push aux abonnés de la zone (commune + rayon) et aux abonnés de la mosquée ; page publique partageable (lien court) pour WhatsApp.
- C4. Pas de commentaires, pas de réactions, pas de compteur. Un seul bouton : « Ajouter à mon agenda ».
- C5. Effacement automatique de l'annonce 7 jours après la prière ; aucun historique public. Le publisher garde un journal privé 12 mois.
- C6. Retrait immédiat sur demande d'un proche (lien « retirer cette annonce » qui notifie le publisher et l'équipe).

### Epic D — Comptes et abonnements

- D1. Famille : aucun compte requis pour A et B. Pour recevoir les annonces : compte léger (email ou Google) avec zones et mosquées suivies, langue de notification.
- D2. Publisher : compte créé par l'équipe après vérification manuelle (appel téléphonique, document), rattaché à une organisation ; plusieurs personnes par organisation.
- D3. Préférences de notification : heures silencieuses, push ou email, par mosquée.

### Epic E — Modération et qualité

- E1. File de modération : chaque première annonce d'un nouveau publisher est relue avant diffusion ; ensuite diffusion immédiate avec relecture a posteriori.
- E2. Toute fiche (cimetière, mosquée, pompes funèbres) porte un badge « vérifié le » ; au-delà de 90 jours, rappel interne de revérification.
- E3. Journal d'audit de chaque publication, modification, retrait.

### Epic F — Back-office (web, usage interne)

- F1. CMS des checklists : une version par région × destination × langue, avec sources, relecteur (nom de l'organisation qui a validé) et date.
- F2. Gestion des fiches (cimetières, mosquées, pompes funèbres, consulats) et des publishers.
- F3. File de modération et de signalements.
- F4. Tableau de bord : annonces publiées, abonnés par zone, checklists commencées et terminées, fiches à revérifier.

### Critères d'acceptation V1

- Une famille à Molenbeek, à 3h du matin, sans réseau, trouve en moins de 60 secondes qui appeler et quels documents préparer.
- Une secrétaire de mosquée publie une janaza en moins de 60 secondes depuis son téléphone ; les abonnés du quartier la reçoivent en moins de 2 minutes.
- Chaque cimetière bruxellois avec parcelle musulmane a une fiche vérifiée auprès de son gestionnaire.
- Aucune annonce ne survit plus de 7 jours après la prière ; aucun nom n'est publié sans la case de consentement.

## 6. Requirements non fonctionnels

La contrainte dominante est humaine : l'utilisateur est en deuil, la nuit, parfois sans maîtriser la langue. La seconde est la confiance : une erreur de règle ou une annonce fausse détruit la réputation du projet en une semaine.

### Sobriété et accessibilité

- N1. Pas de publicité, pas de gamification, pas de notification autre que les annonces de janaza auxquelles l'utilisateur s'est abonné et les rappels d'étapes qu'il a lui-même cochées.
- N2. Police grande par défaut, contraste AAA sur le parcours des 72 heures, boutons d'appel de 56 px minimum, lecture possible avec le téléphone tenu d'une main.
- N3. Support RTL complet pour l'arabe ; le turc et le néerlandais ne sont pas des traductions automatiques du français mais des textes relus par des locuteurs natifs.
- N4. Le parcours des 72 heures et l'annuaire fonctionnent hors ligne après la première ouverture (cache complet, mise à jour silencieuse).

### Données de défunts et de familles

- N5. Le défunt : nom publié uniquement avec consentement explicite du proche, aucune cause de décès, aucune photo, aucune date de naissance. Effacement de l'annonce 7 jours après la prière.
- N6. La famille : aucune donnée nominative stockée côté serveur pour le parcours des 72 heures (état de la checklist en local, partage par lien opaque qui expire après 30 jours).
- N7. Les publishers : nom de l'organisation, contact professionnel, personne de référence vérifiée ; pas de données sur les fidèles.
- N8. Hébergement et traitement dans l'Union européenne ; registre des traitements, politique de confidentialité FR/NL/AR/TR et DPIA avant la bêta publique. Base légale : intérêt légitime pour l'annuaire public, consentement pour les abonnements et les annonces nominatives.
- N9. Droit à l'effacement en un tap pour les comptes, et procédure de retrait d'annonce traitée en moins d'une heure en journée.

### Exactitude des règles

- N10. Chaque règle encodée (délai, document, condition d'un cimetière) porte sa région, sa source (URL ou nom de l'interlocuteur) et sa date de vérification ; une règle non revérifiée depuis 180 jours est affichée avec un avertissement.
- N11. Les checklists sont relues par au moins une pompe funèbre et une mosquée partenaires avant publication, et l'app indique qui a relu.
- N12. L'app ne donne jamais d'avis religieux ; les questions de rite renvoient vers la mosquée choisie.

### Disponibilité et exploitation

- N13. Disponibilité visée 99,9 % : les décès n'attendent pas les heures de bureau. Déploiements en journée uniquement, rollback en une commande.
- N14. Push délivré en moins de 2 minutes pour 95 % des annonces ; fallback email automatique si le push échoue.
- N15. Infra ≤ 50 €/mois en V1 ; même fournisseur et mêmes scripts que StageKamp.
- N16. Sauvegarde quotidienne, restauration testée chaque trimestre, logs sans nom de défunt ni de famille.

### Qualité

- N17. Tests unitaires sur les règles (expiration des annonces, anonymisation, sélection de la checklist), tests d'intégration sur l'API, tests de rendu RTL sur les écrans clés.
- N18. Android 10 minimum ; iOS 16 minimum en V2.

## 7. Modèle de données et flux de publication

Contrairement à StageKamp, il n'y a pas de pipeline d'ingestion automatique : les données sont peu nombreuses, sensibles et saisies à la main par des humains vérifiés. Le cœur du système est le flux de publication d'une annonce et son expiration.

### Entités principales

| Entité | Champs clés | Notes |
|---|---|---|
| `Organization` | id, type (mosquée, pompes funèbres, commune, intercommunale, consulat), nom, adresse, commune, région, langues, contact janaza, garde 24/7, services (lavage, transport, rapatriement par pays), vérifié le, vérifié par | Fiche publique ; les champs de contact sont professionnels |
| `Publisher` | id, organization_id, account_id, rôle, vérifié le, méthode de vérification | Une organisation peut avoir plusieurs publishers |
| `Cemetery` | id, nom, commune gestionnaire, région, adresse (PostGIS), type de parcelle (carré musulman, multiconfessionnel), conditions (résidents, concessions, durée, linceul, orientation), places disponibles (nullable), source, vérifié le | Les places disponibles ne sont affichées que si une source les publie |
| `Announcement` | id, publisher_id, organization_id, deceased_display (nom ou formule anonyme), consent_name (bool), gender, prière après (fajr … isha), date, heure estimée, lieu de prière, lieu d'inhumation (nullable), langue, statut (brouillon, en relecture, publié, retiré, expiré), publié le, expire le | `expire le` = date de prière + 7 jours, calculé, non modifiable |
| `Subscription` | id, account_id, type (zone, organisation), commune + rayon ou organization_id, langue, heures silencieuses | Déclenche les push C3 |
| `Checklist` | id, région, destination, langue, version, contenu (JSON structuré), sources, relu par, relu le | Versionnée dans le repo et importée ; jamais éditée en base directement |
| `ChecklistShare` | id, token opaque, checklist_id, état (JSON), expire le | État partagé entre proches, sans compte, 30 jours |
| `Report` | id, cible (fiche ou annonce), type, commentaire, statut | Signalements B6 et retraits C6 |
| `AuditLog` | id, acteur, action, cible, horodatage | Toute publication, modification, retrait |

### Flux de publication d'une annonce

1. Le publisher ouvre le formulaire (mobile ou web), choisit son organisation, remplit date, prière et lieu, coche ou non le consentement au nom.
2. Validation : date dans les 10 prochains jours, mosquée existante, nom absent si consentement non coché.
3. Si c'est la première annonce de ce publisher, statut « en relecture » et notification à l'équipe ; sinon statut « publié ».
4. Publication : page web publique créée (lien court), push aux abonnés de la zone et de l'organisation, dans la langue de chacun ; email de secours si le push échoue sous 2 minutes.
5. Modification : le publisher peut corriger heure ou lieu ; les abonnés reçoivent un push « mise à jour » une seule fois.
6. Retrait : par le publisher, par l'équipe, ou via le lien de retrait d'un proche ; la page publique affiche « annonce retirée » puis disparaît.
7. Expiration : job horaire qui passe les annonces à « expiré » 7 jours après la prière et purge `deceased_display` ; le publisher conserve un journal privé sans nom pendant 12 mois.

**Contenu des checklists** : un fichier par combinaison région × destination (`content/checklists/bxl-inhumation.yaml`, `content/checklists/bxl-rapatriement-ma.yaml`, etc.), traduit en quatre langues, avec pour chaque étape : titre, moment, qui, où, documents, coût indicatif, source, date de vérification. Un script valide le schéma et importe en base à chaque déploiement.

## 8. Stack technique

Même stack que StageKamp, volontairement : un seul développeur ne doit maintenir qu'un seul squelette. Les différences tiennent en trois points : pas de pipeline LLM, support RTL, et un portail publisher web.

| Couche | Choix | Pourquoi | Différence avec StageKamp |
|---|---|---|---|
| Mobile (Android d'abord, iOS en V2) | Kotlin Multiplatform + Compose Multiplatform, Ktor client, SQLDelight, Koin | Même base de code, mêmes conventions ; cache offline indispensable (N4) | Support RTL (arabe) dès le premier écran ; polices et tailles accessibles par défaut |
| Backend | Kotlin + Spring Boot 3, Spring Security, Spring Data JPA, Flyway, OpenAPI | Réutilise le template backend de StageKamp (auth Firebase, erreurs RFC 9457, pagination) | Job horaire d'expiration et de purge ; pas de module d'ingestion |
| Base de données | PostgreSQL 16 + PostGIS | Géorecherche des cimetières et mosquées | Volume faible ; politique de rétention appliquée par migrations et jobs |
| Auth | Firebase Authentication (email link, Google ; Apple en V2) | Comptes légers pour abonnés et publishers | Rôles publisher et admin portés côté backend, jamais dans le token seul |
| Push | Firebase Cloud Messaging, topics par zone et par organisation | Diffusion rapide à des milliers d'abonnés sans boucle serveur | Fallback email (Postmark ou Brevo, EU) si le push n'est pas délivré en 2 minutes |
| Portail publisher et back-office | Angular 18+, deux apps dans le même workspace : `publisher` (formulaire d'annonce, journal) et `admin` (fiches, modération, CMS) | Les secrétaires de mosquée publient souvent depuis un PC ; l'app mobile offre le même formulaire | Nouveau par rapport à StageKamp |
| Pages publiques | Astro, déployé sur Cloudflare Pages : une page par annonce (lien court, expire avec l'annonce) et par cimetière | Partage WhatsApp et SEO « cimetière musulman + commune » | Pages d'annonce régénérées à chaque publication via webhook |
| Contenu | Checklists en YAML versionné dans le repo, schéma validé en CI, import à chaque déploiement | Relecture par des partenaires via pull request ou export, historique complet | Nouveau |
| Cartes | MapLibre + OpenStreetMap | Gratuit, EU | — |
| Hébergement | Même VPS fournisseur que StageKamp (Hetzner ou Scaleway), conteneur séparé, base séparée | Isolation des données, coûts mutualisés | Monitoring d'uptime externe (N13) |
| Observabilité | Sentry EU, logs JSON sans données personnelles, Grafana Cloud | — | Alerte si une annonce n'a pas été diffusée en 2 minutes |
| CI/CD | GitHub Actions, Fastlane | — | Fenêtre de déploiement en journée uniquement |
| Repo | Monorepo : `/mobile`, `/backend`, `/web-admin` (Angular publisher + admin), `/web-public` (Astro), `/content`, `/infra`, `/docs` | Un seul `CLAUDE.md` | — |

Versions à figer dans `docs/VERSIONS.md` : les mêmes que StageKamp au moment du démarrage de M2, pour partager les mises à jour.

```mermaid
---
title: Les annonces passent par des publishers vérifiés avant les familles
---
graph LR
    PUB["<b>Publishers</b><br/>Mosquées<br/>Pompes funèbres"]
    PORTAIL["<b>Portail publisher</b><br/>Angular<br/>Annonce en 60 s"]
    ADMIN["<b>Admin (Angular)</b><br/>Fiches, modération<br/>Import checklists"]
    FIREBASE["<b>Firebase (EU)</b><br/>Auth : email, Google<br/>FCM : push par zone"]
    API["<b>API Spring Boot</b><br/>REST /api/v1, rôles<br/>Job expiration 7 j"]
    APP["<b>App familles (KMP)</b><br/>72 h offline, carte<br/>Annonces, FR/NL/AR/TR"]
    YAML["<b>Contenu YAML</b><br/>Checklists × région<br/>Validé en CI"]
    DB["<b>Postgres + PostGIS</b><br/>Annonces, fiches<br/>Rétention, purge"]
    WEB["<b>Pages publiques</b><br/>Astro, noindex<br/>Lien court WhatsApp"]

    PUB -->|"annonce"| PORTAIL
    PORTAIL -->|"POST annonces"| API
    ADMIN -->|"fiches, modération"| API
    FIREBASE -->|"auth, push"| APP
    API --> APP
    API <-->|"lecture, écriture"| DB
    YAML -->|"import à chaque déploiement"| DB
    DB -->|"webhook, build"| WEB

    style APP stroke:#2978d5,stroke-width:2px
```

*architecture V1 · 9 composants, un seul backend*

Les familles ne touchent jamais au portail ni à l'admin : elles lisent l'app ou une page publique. Tout ce qui est publié est passé par un publisher vérifié, l'API, et la politique de rétention de la base.

## 9. Business plan

Janaza BE est d'abord un projet d'utilité publique : année 1 sans revenu et financée par des subsides, année 2 avec des partenaires institutionnels, année 3 avec le pré-arrangement comme seul vrai marché. Tous les chiffres sont des hypothèses à remplacer par les mesures réelles.

**Règle de base** : aucune famille ne paie jamais rien, et aucun écran du parcours des 72 heures ne contient d'offre commerciale. Les revenus viennent des organisations.

### Année 1 (2026-11 → 2027-10) : couverture et confiance, 0 € de revenu

- Objectifs : 19 communes bruxelloises cartographiées, 20 mosquées et 5 pompes funèbres publishers, 3 000 abonnés aux annonces, checklists relues par au moins deux organisations.
- Financement : subsides plutôt que capital. Pistes à instruire en M0 : Région bruxelloise (cohésion sociale, pouvoirs locaux dans le prolongement de l'appel à projets cimetières), Fondation Roi Baudouin, Vlaamse overheid (intégration et egalité des chances), fonds communaux. Objectif : 15 000 à 30 000 € pour couvrir contenu, traductions et juridique.
- Coûts : stores ≈ 125 €, infra ≈ 480 €, traductions AR/TR/NL relues ≈ 4 000 €, juridique (CGU, privacy, DPIA) ≈ 2 000 €, impression de flyers pour mosquées ≈ 500 €. Total ≈ 7 100 €, hors temps.

### Année 2 (2027-11 → 2028-10) : partenaires institutionnels

| Source | Hypothèse | Revenu annuel estimé |
|---|---|---|
| Pompes funèbres : fiche enrichie et garde affichée | 25 pompes funèbres × 600 €/an | 15 000 € |
| Assurances rapatriement et fonds funéraires : vérification de couverture intégrée, lien direct | 2 partenaires × 10 000 €/an | 20 000 € |
| Communes et intercommunale : publication des places et conditions, tableau de bord | 3 × 3 000 €/an | 9 000 € |
| Subsides reconduits | 1 ou 2 programmes | 10 000 à 20 000 € |
| **Total année 2** | | **≈ 55 000 à 65 000 €** |

- Coûts année 2 : infra ≈ 1 200 €, traductions et contenu ≈ 3 000 €, comptabilité et juridique ≈ 2 500 €, événements communautaires ≈ 2 000 €.

### Année 3 (2028-11 → 2029-10) : pré-arrangement

- Le pré-arrangement (choisir et financer ses funérailles de son vivant) est le seul produit avec un marché réel : commission ou frais de dossier sur des contrats conclus avec des pompes funèbres et assureurs partenaires, hors de l'app familles (V2, section 3).
- Hypothèse : 400 dossiers × 150 € de frais = 60 000 €, plus 5 assureurs ou banques partenaires × 10 000 € = 50 000 €, plus communes et pompes funèbres ≈ 30 000 €. Revenu visé : 130 000 à 150 000 €.

### Signaux qui déclenchent chaque étape

- Démarcher les pompes funèbres : ≥ 2 000 abonnés actifs dans leur zone.
- Démarcher un assureur : ≥ 10 000 abonnés et ≥ 500 checklists « rapatriement » terminées.
- Lancer le pré-arrangement : ≥ 50 demandes spontanées de familles via le formulaire de contact.

**Structure juridique** : à trancher en M0. Une asbl correspond à la mission et facilite subsides et partenariats avec les mosquées et communes ; les revenus commerciaux de l'année 3 peuvent passer par une SRL séparée (celle de StageKamp, par exemple) qui facture l'asbl pour le développement.

## 10. Partenaires, concurrence et positionnement

Il n'y a pas de concurrent, il y a des partenaires à convaincre ; le projet vaut exactement ce que valent les organisations qui acceptent d'y publier.

| Acteur | Rôle pour Janaza BE | Ce qu'il y gagne | Risque |
|---|---|---|---|
| Exécutif des Musulmans de Belgique (EMB) | Caution morale, relecture des checklists, accès aux mosquées reconnues | Un outil neutre qu'il peut recommander | Lenteur ; ne pas en faire une dépendance |
| Intercommunale d'inhumation (Bruxelles) et gestionnaires de cimetières | Source officielle des conditions et des places | Moins d'appels, une communication claire vers les familles | Réticence à publier des chiffres de places |
| Mosquées (Bruxelles, Anvers, Gand, Liège, Charleroi) | Publishers des annonces, salle de lavage, relais vers les familles | Publication en 1 minute, portée au-delà de WhatsApp | Multiplicité des fédérations ; approcher chaque mosquée individuellement |
| Pompes funèbres musulmanes | Publishers, relecture des checklists, garde 24/7 | Visibilité vérifiée, pas d'avis publics | Attentes commerciales à cadrer dès le départ |
| Fonds funéraire Diyanet (DITIB) et assurances rapatriement (banques marocaines, assureurs) | Partenaires V3 pour la vérification de couverture | Moins de dossiers incomplets | Sensibilité politique autour de la Diyanet en Flandre ; rester un relais d'information, pas un partenaire exclusif |
| Consulats du Maroc et de Turquie | Source des documents de rapatriement | Familles mieux préparées | Informations changeantes ; vérifier à chaque trimestre |
| Communes et Région bruxelloise | Source des règles, financeur potentiel, client V3 | Prolongement citoyen de la cartographie annoncée en 2026 | Cycle politique |
| Salat Janaza (app française, 2019), groupes Facebook « décès » | Références, pas concurrents | — | Un acteur français ou une fédération pourrait lancer un équivalent ; la vitesse et la vérification font la différence |

Positionnement en une phrase : « Le guide neutre et vérifié des funérailles musulmanes en Belgique, dans ta langue, même à 3h du matin. »

Trois choix qui distinguent le projet : la neutralité (aucune fédération, aucun rite privilégié), la vérification (chaque règle et chaque publisher sont contrôlés et datés), et la sobriété (rien n'est vendu à une famille en deuil).

## 11. Roadmap et jalons

**Lancement public à Bruxelles fin mai 2027, mosquées embarquées avant le Ramadan**

Janaza BE : jalons de novembre 2026 à mai 2028, un bloc par chantier

| Chantier | Début | Fin |
|---|---|---|
| M0 Terrain, entretiens | 2 nov 2026 | 18 déc 2026 |
| M1 Contenu, carte BXL | 7 déc 2026 | 26 fév 2027 |
| Ramadan 2027 | 8 fév 2027 | 9 mar 2027 |
| M2 Backend, portail | 11 jan 2027 | 19 mar 2027 |
| M3 Android bêta fermée | 22 mar 2027 | 14 mai 2027 |
| **Lancement public BXL** | 31 mai 2027 | — |
| M4 Flandre et Wallonie | 7 jun 2027 | 29 oct 2027 |
| M5 iOS (Compose MP) | 13 sep 2027 | 17 déc 2027 |
| M6 Pré-arrangement | 10 jan 2028 | 26 mai 2028 |

*roadmap · 7 chantiers, le Ramadan et le lancement, nov. 2026 à mai 2028*

Le Ramadan 2027 (vers le 8 février au 9 mars, à confirmer) tombe en plein chantier : les mosquées partenaires doivent être signées avant, elles n'auront pas de temps pendant ; le lancement public se fait après l'Aïd al-Adha (mi-mai 2027). Contenu de chaque jalon :

- M0 : entretiens avec l'intercommunale d'inhumation, l'EMB, trois pompes funèbres et dix familles ; inventaire des cimetières des trois régions ; choix de la structure juridique ; dépôt d'une première demande de subside.
- M1 : rédaction des checklists (Bruxelles × inhumation, rapatriement Maroc, rapatriement Turquie, autre) en FR, relecture par deux organisations, traductions NL/AR/TR ; fiches des 19 communes bruxelloises et de leurs cimetières ; maquettes des 5 écrans clés.
- M2 : monorepo à partir du template StageKamp, backend, portail publisher Angular, back-office, pages publiques Astro, job d'expiration ; politique de confidentialité et DPIA.
- M3 : app Android (72 heures, carte, annonces, abonnements) en bêta fermée avec 3 mosquées, 2 pompes funèbres et 30 familles volontaires ; mesure du délai de diffusion des annonces.
- Lancement : Play Store, communication par les mosquées partenaires et un média communautaire ; flyers dans les salles de lavage.
- M4 : Anvers, Gand, Liège, Charleroi : cimetières, checklists régionales Flandre et Wallonie, mosquées publishers ; premiers partenariats pompes funèbres.
- M5 : cible iOS via Compose Multiplatform, App Store avant fin 2027.
- M6 : pré-arrangement (V2), dossier famille partagé, premières discussions avec assureurs et fonds funéraires.

## 12. Risques et mitigations

Le risque numéro un est la confiance : une règle fausse, une annonce erronée ou un soupçon de parti pris, et les mosquées cessent de publier.

| Risque | Probabilité | Impact | Mitigation |
|---|---|---|---|
| Règle ou délai erroné dans une checklist (document manquant, cimetière mal décrit) | Élevée | Critique | Chaque règle sourcée et datée (N10), relue par deux organisations (N11), revérification trimestrielle, signalement en 2 taps |
| Fausse annonce de janaza ou annonce publiée sans accord de la famille | Moyenne | Critique | Publishers vérifiés à la main, première annonce relue, case de consentement obligatoire, retrait en une heure, journal d'audit |
| Perception de parti pris (fédération, rite, pays, politique) | Moyenne | Élevé | Charte de neutralité publiée dans l'app, conseil consultatif avec des profils variés, aucune exclusivité avec une fédération ou un fonds |
| Mosquées qui continuent sur WhatsApp | Élevée | Élevé | Publication en moins de 60 secondes, lien partageable vers WhatsApp (l'app complète WhatsApp au lieu de le remplacer), démonstration en personne dans chaque mosquée |
| Communes qui refusent de publier les places disponibles | Élevée | Moyen | Afficher conditions et contacts sans les chiffres ; proposer un formulaire trimestriel simple ; s'appuyer sur la cartographie régionale annoncée en 2026 |
| Attentes commerciales des pompes funèbres (classement, avis, exclusivité) | Moyenne | Moyen | Règles écrites dès M0 : ordre alphabétique ou par distance, pas d'avis, pas d'exclusivité |
| Charge émotionnelle et modération pour un solo dev | Moyenne | Élevé | Bénévoles relais par ville, astreinte partagée, procédures écrites pour les retraits |
| Faille de confidentialité (nom de défunt indexé, lien partagé qui fuit) | Faible | Critique | Pages d'annonce en `noindex`, liens opaques, expiration automatique, audit avant la bêta |
| Absence de subsides en année 1 | Moyenne | Moyen | Coût total ≈ 7 000 € ; le projet reste faisable en autofinancement avec traductions bénévoles |
| Compose Multiplatform iOS et RTL | Moyenne | Moyen | Spike RTL dès M2 ; fallback Flutter pour les écrans concernés |

## 13. Consignes de travail pour Claude Code

Pars du template StageKamp, construis d'abord ce qui ne demande aucune donnée sensible (contenu, carte, portail), et n'active la diffusion d'annonces que lorsque la modération et l'expiration sont testées de bout en bout.

### Méthode

1. Avant toute ligne de code : lis ce plan, propose un découpage du jalon en cours en tâches de moins d'une demi-journée, liste tes questions dans la section 14. Avance sur ce qui est clair.
2. Réutilise le monorepo StageKamp comme template : même structure, mêmes conventions, mêmes versions (`docs/VERSIONS.md`). Toute amélioration du template remonte dans les deux projets.
3. Une décision d'architecture = un ADR dans `docs/adr/`. Les décisions de contenu (comment une règle est formulée, qui l'a relue) vont dans `content/CHANGELOG.md`.
4. Chaque feature arrive avec ses tests ; les règles d'expiration, d'anonymisation et de sélection de checklist ont une couverture de 100 %.
5. Aucune donnée réelle de défunt en développement ni en staging : jeux de données fictifs générés, noms manifestement factices.
6. Pas de secrets dans le repo ; `.env.example` et `infra/bootstrap.sh` montent l'environnement complet en une commande.
7. Les textes de l'UI ne sont jamais écrits directement en arabe ou en turc par Claude Code : il produit le FR, marque les clés à traduire, et les traductions arrivent par des relecteurs humains (fichier de ressources par langue avec statut « à relire »).

### Conventions

- Monorepo : `/mobile` (KMP + Compose), `/backend` (Spring Boot), `/web-admin` (Angular : apps `publisher` et `admin`), `/web-public` (Astro), `/content` (checklists YAML, fiches), `/infra`, `/docs`.
- Code, commits, PR : anglais, Conventional Commits (`feat(announcements): …`, `content(bxl): …`).
- API : OpenAPI 3, `/api/v1`, erreurs RFC 9457, pagination par curseur ; endpoints publics en lecture sans auth, endpoints publisher avec rôle vérifié côté serveur.
- Base : Flyway uniquement, UUID v7, colonnes de rétention (`expires_at`, `purged_at`) sur toute table contenant un nom.
- Mobile : module `shared` pour domaine et API ; thème avec échelle typographique accessible ; tests de rendu RTL sur les écrans des 72 heures et des annonces.
- Contenu : un fichier YAML par région × destination, schéma JSON validé en CI, chaque étape avec `source`, `verified_at`, `reviewed_by`.
- Qualité : ktlint + detekt, ESLint + Prettier, GitHub Actions bloquant.

### Premières tâches (M0 à M2)

- [ ] Scaffolder le monorepo depuis le template StageKamp, avec `CLAUDE.md`, `docs/PLAN.md` (ce document), `docs/adr/0001-reuse-stagekamp-template.md`.
- [ ] Définir le schéma JSON des checklists et écrire `content/checklists/bxl-inhumation.yaml` en FR à partir des entretiens M0, avec les champs source et vérification.
- [ ] Backend : entités de la section 7, migrations, endpoints `GET /organizations`, `GET /cemeteries` (géo + filtres), `GET /checklists/{region}/{destination}`, `POST /announcements` (publisher), `GET /announcements` (zone), `POST /reports`.
- [ ] Job horaire d'expiration et de purge des annonces, avec tests sur les cas limites (fuseau, annonce modifiée, annonce retirée).
- [ ] Portail publisher Angular : connexion, formulaire d'annonce en 60 secondes, journal privé.
- [ ] Back-office Angular : fiches, publishers, file de modération, import des checklists.
- [ ] Pages publiques Astro : page d'annonce (`noindex`, lien court, expiration) et page cimetière.
- [ ] Mobile : squelette KMP, écran d'entrée des 72 heures (deux questions), checklist hors ligne, carte, flux d'annonces, abonnement à une zone.
- [ ] Infra : conteneur séparé sur le VPS partagé, base dédiée, monitoring d'uptime externe, sauvegarde quotidienne.
- [ ] Juridique : politique de confidentialité FR/NL/AR/TR, registre des traitements, charte de neutralité dans `docs/legal/`.

## 14. Questions ouvertes

À trancher avant la fin de M0 ; Claude Code ajoute ses propres questions à la suite.

- [ ] Nom définitif et domaine ; « Janaza BE » est un nom de travail. Vérifier qu'il reste compréhensible pour les familles turques (« cenaze »).
- [ ] Structure juridique : asbl dès le départ (subsides, partenariats) avec développement facturé par une SRL, ou SRL unique avec StageKamp ?
- [ ] Conseil consultatif : qui (imam, pompes funèbres, juriste, gestionnaire de cimetière, deux parents) et à quelle fréquence ?
- [ ] Faut-il afficher le nom du défunt par défaut (usage courant dans les annonces de mosquée) ou l'anonymat par défaut avec option nominative ?
- [ ] Les annonces doivent-elles aussi couvrir les veillées et condoléances (adresse de la famille), ou uniquement la prière et l'inhumation ? Risque de données personnelles vs attente réelle des familles.
- [ ] Quelles destinations de rapatriement en V1 au-delà du Maroc et de la Turquie (Algérie, Tunisie, Pakistan, Afrique subsaharienne) ?
- [ ] Horaires de prière : les prendre de chaque mosquée (publication manuelle) ou d'une source de calcul avec choix de méthode ? Position de neutralité à écrire.
- [ ] État réel du linceul à Bruxelles en 2026 (arrêtés d'application de l'ordonnance de 2013) et en Wallonie : à vérifier auprès de l'intercommunale et de l'UVCW avant d'écrire la checklist.
- [ ] Subsides : quels appels sont ouverts entre novembre 2026 et mars 2027, et lesquels acceptent une asbl en création ?
- [ ] Lancer d'abord à Bruxelles seule, ou Bruxelles + Anvers ensemble pour couvrir FR et NL dès le premier jour ?

### Décisions et choix par défaut ajoutés le 2026-10-28 (Claude Code, validés par le fondateur)

Décisions du fondateur :
- Rythme : Janaza avance à pleine vitesse (≈ 5 demi-journées par semaine), en parallèle de StageKamp. Risque assumé sur la bêta StageKamp du 18 janvier 2027.
- Nom du défunt : anonyme par défaut (« un frère / une sœur de la communauté ») ; le nom n'apparaît que si la case de consentement de la famille est cochée (tranche la question 4 ci-dessus).
- Lancement public de mai 2027 : Bruxelles seule, UI en FR, NL, AR et TR dès le premier jour (tranche la dernière question ci-dessus).

Écarts avec la section 8, détaillés dans les ADR 0002 à 0008 :
- Versions alignées sur StageKamp : Spring Boot 4.1 (et non 3), PostgreSQL 18 + PostGIS 3.6 (et non 16), Angular 22, Java 25, minSdk 29.
- Push : envoi FCM par appareil (API HTTP v1, code StageKamp), message de type data contenant seulement l'identifiant de l'annonce, au lieu de topics par zone : les topics ne savent ni faire « commune + rayon » ni dire quel abonné n'a rien reçu, ce qu'exige le repli email (N14). Aucun nom de défunt ne transite par Google.
- Email de repli : Brevo (UE).
- Pages publiques : Astro en mode hybride sur le VPS (page d'annonce rendue côté serveur, `noindex`, `Cache-Control: no-store` ; pages cimetières statiques) au lieu de Cloudflare Pages, pour le retrait immédiat (C6) et l'hébergement UE (N8).
- Fiches : cimetières et consulats en YAML dans `/content` (sourcés, revus par pull request, importés comme les checklists) ; mosquées et pompes funèbres en base via le back-office.

Choix par défaut (modifiables) :
- Firebase Auth et FCM : exception hors UE documentée, comme dans StageKamp ; aucune donnée de défunt envoyée à Google.
- Traductions : Claude Code écrit le FR ; le NL peut être un brouillon marqué « à relire » ; l'AR et le TR ne sont jamais écrits par Claude Code. Le RTL est testé avec la pseudo-locale Android `ar-XB`.
- Horaires de prière : pas d'horaires calculés en V1 ; seulement « après Dhuhr » (etc.) dans les annonces et ce que publie la mosquée.
- Destinations V1 : inhumation en Belgique, rapatriement Maroc, Turquie, « autre pays » générique.
- Veillées et condoléances : hors V1 (aucune adresse de famille).
- iOS (M5) : le poste de développement n'a pas de Mac ; runner macOS ou Mac à prévoir avant septembre 2027.

### Vérification des faits de la section 2 et nouvelles questions (2026-10-28, M0-01 à M0-04)

Le texte des sections 1 à 13 reste celui du PDF. La recherche documentaire du 2026-10-28 (`docs/sources/README.md`, chaque fait avec son URL) corrige ou nuance les faits suivants de la section 2 :
- Saturation « à partir de juin 2025 » (Hespress) : prévision de 2024, repoussée par les cessions de parcelles de Schaerbeek ; la saturation du cimetière de l'intercommunale est projetée fin 2026 (déclaration ministérielle, presse).
- Anderlecht (RTBF) : l'article date de 2020 ; il s'agit d'une concession pour trois corps, et non de trois concessions. Son caractère obligatoire est contradictoire et reste à confirmer auprès de la commune.
- « Seuls 5 cimetières bruxellois ont un carré musulman » (ULiège) : annexe d'un mémoire de 2019, pas une source officielle. L'ordonnance du 29/11/2018 impose une parcelle pour les rites des convictions reconnues dans chaque cimetière d'ici le 01/01/2029.
- « Cinq hectares à la Ville de Bruxelles » (BX1) : le terrain (Hoogveld) est situé à Berchem-Sainte-Agathe, en zone verte protégée, et son usage est contesté ; un des 14 dossiers est celui de l'intercommunale.
- Linceul (L'Avenir) : à Bruxelles, il n'est utilisable que depuis l'arrêté du 20/12/2018, en vigueur le 18/01/2019 (l'ordonnance de 2013 n'a jamais eu d'arrêté d'exécution) ; la Flandre l'autorise depuis 2004.
- Environ 1 100 inhumations pendant le Covid (Bladi) : chiffre d'une dépêche Belga pour le seul cimetière d'Evere, sans source officielle.
- Fonds funéraire de la Diyanet (Memurlar) : l'article porte sur le fonds de DITIB en Allemagne ; le fonds pertinent est celui de la Diyanet de Belgique.

Questions ajoutées, à trancher pendant les entretiens M0 avant d'écrire la checklist `bxl-inhumation` :
- [ ] Délai minimal de 24 heures avant une inhumation à Bruxelles : le site régional l'indique, le commentaire de Bruxelles Pouvoirs Locaux le réserve à la crémation. À confirmer auprès de l'intercommunale et d'un service d'état civil.
- [ ] Qui déclare le décès : « deux adultes » selon le site régional, l'attestation du médecin seule selon l'article 55 du Code civil depuis 2019.
- [ ] Linceul en pratique : les normes techniques de 2018 (étanchéité, perméabilité) laissent penser qu'une enveloppe certifiée est exigée plutôt qu'un tissu ordinaire. Quelles enveloppes les cimetières acceptent-ils réellement ?
- [ ] Rapatriement vers le Maroc : quel consulat couvre Bruxelles, quels documents et quels frais (rien n'est publié) ; quel service communal délivre le laissez-passer mortuaire, avec quel délai.
- [ ] Subsides : aucun appel ouvert entre novembre 2026 et mars 2027 n'accepte clairement une asbl en création ; la langue des statuts (FR, NL ou bilingue) détermine les financeurs accessibles (COCOF, Vlaamse overheid, COCOM). À trancher avec la structure juridique.

### Décisions du fondateur du 2026-10-28 (suite, questions de l'architecte)

- Première annonce (E1) : pendant l'appel de vérification, le nouveau publisher publie avec l'équipe une annonce test fictive, qui compte comme sa première annonce relue. Ses vraies annonces sont ensuite diffusées immédiatement, avec relecture a posteriori.
- Report de la prière : le publisher peut décaler la date vers plus tard, dans la limite de 10 jours. L'expiration est recalculée et les abonnés reçoivent un seul push « mise à jour ».
- Partage de checklist (A3, N6) : l'état partagé est chiffré sur le téléphone et ne s'ouvre que dans l'app en V1. Une vue navigateur, avec la clé dans le fragment de l'URL, est reportée.
- Pas de CDN ni de Cloudflare devant Janaza en V1 : hébergement 100 % UE, rate limiting par compte dans le backend. À réévaluer en cas d'attaque.

### Décisions du fondateur du 2026-10-28 (suite, revue privacy des ADR)

Réponses aux questions de `docs/legal/revue-adr-0003-0007.md`, section 6 :
- Notifications (R1) : toujours sans nom (« Prière de janaza — <mosquée>, après <prière> »). Le nom n'est visible qu'en ouvrant l'annonce.
- Durée d'affichage du nom : jusqu'au lendemain de la prière. L'annonce reste ensuite visible sans nom jusqu'à J+7, puis elle est effacée (C5).
- Signalement « nom publié sans accord » (R2) : le nom est masqué immédiatement, sans attendre l'équipe. Le publisher et l'équipe vérifient ensuite.
- Tableau de bord F4 : les checklists commencées et terminées sont comptées seulement avec l'accord explicite de la personne, demandé dans l'app hors du premier écran, sous forme de compteurs anonymes sans identifiant d'appareil.

Choix par défaut retenus pour les autres questions (modifiables) :
- Flux d'annonces sans compte : annonces anonymes ; le nom est réservé aux abonnés et aux détenteurs du lien (R3).
- Comptes inactifs : supprimés après 12 mois, avec un avertissement 30 jours avant (R15).
- Email de repli : actif par défaut, avec un lien de désinscription ; il contient la date, la prière et le lien, sans nom de défunt ni de mosquée (R10).
- Sauvegardes : 30 jours au plus (R8).
- Nom après publication : on ne peut pas ajouter un nom après la soumission ; on peut seulement corriger son orthographe (R18).
- Observabilité : pas de Grafana Cloud en V1 ; monitoring d'uptime chez un fournisseur de l'UE, choisi en M2-38 (R13).

Restent ouvertes : qui traite les demandes de retrait la nuit et le week-end, et chez quel fournisseur arrive la messagerie de l'équipe (à inscrire au registre, L-01).

### Passages du plan remplacés par les ADR révisés le 2026-10-28

Le texte transcrit des sections 1 à 13 n'est pas modifié. Ces passages sont désormais régis par les ADR :
- Section 5, E1, et section 7, flux de publication, étape 3 : plus d'état « en relecture ». La première annonce relue est l'annonce test faite pendant la vérification ; ensuite, la relecture se fait après publication (ADR 0003).
- Section 7, flux, étapes 5 et 7 : la date de prière peut être reportée vers plus tard. Le nom est effacé le lendemain de la prière, l'annonce à J+7 (ADR 0003).
- Section 5, C4 : la page publique propose, outre « Ajouter à mon agenda », le partage et le retrait par un proche, sans commentaire, réaction ni compteur (ADR 0005).
- Section 8 et schéma d'architecture : Firebase n'est pas « EU » mais une exception hors UE documentée ; Sentry aussi ; pas de Grafana Cloud ni de Cloudflare en V1 (ADR 0007).

### Décisions du fondateur du 2026-10-29 (questions de l'architecte, sprint 2)

- Bêta fermée : si la relecture N11 n'est pas terminée, les checklists en brouillon peuvent être servies pendant la bêta, avec un bandeau « Version en cours de relecture — vérifiez auprès de votre pompe funèbre ». Le lancement public exige des checklists relues (ADR 0006, amendement du 2026-10-29).
- Cimetières prévus mais pas encore ouverts : non affichés dans l'app en V1. Ils restent dans les sources et l'API ne les renvoie que sur demande explicite.
- Zones couvertes par les pompes funèbres : décrites au niveau de la région en V1.
- Relecteurs des checklists (N11) : nommés publiquement s'ils donnent leur accord écrit ; sinon « Relu par une mosquée et une pompe funèbre partenaires ». La question est posée aux partenaires pendant les entretiens M0.

### Décisions du fondateur du 2026-10-29 (relecture privacy des signalements, M2-14)

- Signalement « nom publié sans accord » : aucun commentaire libre (règle en base) ; le nom est masqué immédiatement.
- Rappel d'une famille : le signalement reste anonyme ; après l'envoi, l'app et la page affichent le contact de l'équipe. Aucune coordonnée de la famille n'est stockée.
- Signalements sur une fiche de l'annuaire : supprimés 30 jours après la décision de l'équipe, et au plus tard 90 jours après leur création.
- Signalement d'une annonce : il désigne l'annonce par l'identifiant de son lien court, connu seulement des abonnés et des détenteurs du lien, jamais par son identifiant interne.

Choix par défaut : le commentaire d'un signalement sur une annonce est purgé avec le retrait, l'anonymisation ou la purge de l'annonce, et à la décision de l'équipe ; aucun environnement n'est joignable depuis Internet avant que la purge des signalements existe (M2-20).

### Décisions du fondateur du 2026-10-31 (specs du sprint 3)

- Charge du sprint 3 : le dépassement estimé d'environ 2 DJ (M2-15 et M2-21 à 1,5 DJ chacune, correctifs du schéma des checklists et des communes hors Région) est accepté. Le sprint 4 glisse d'autant ; la marge de mars l'absorbe, les dates de bêta et de lancement ne changent pas.
- Une tâche backend M2-27b (environ 1 DJ) est ajoutée au début du sprint 4 : API admin de création, de modification et de vérification des fiches mosquées et pompes funèbres, nécessaire aux écrans de M2-27.

### Choix par défaut du 2026-10-31 (relecture privacy des specs du sprint 3, `docs/legal/sprint-3-specs-annonces.md`)

Retenus par le lead sur la recommandation du privacy-officer, modifiables par le fondateur :
- Le flux public sans compte ne porte aucun identifiant d'annonce, et son curseur ne contient ni l'UUID ni l'heure de création (P1) : l'UUID est celui qui part chez Google dans le push.
- Une ligne `publisher` purgée est supprimée 12 mois après sa purge ; une invitation jamais utilisée est purgée après 30 jours (P3).
- Pas de case de consentement de l'article 9 dans le portail des publishers tant que l'avocat n'a pas répondu ; d'ici là, tous les comptes sont fictifs, dans tous les environnements.

Questions ouvertes :
- [ ] Avant les emails de M2-33, qui surveille la file des signalements en journée pour tenir l'heure de N9 ? (complète la question de la nuit et du week-end)
- [ ] Pour l'avocat : base légale de l'article 9 pour les publishers (9.2.e ou consentement, fragile sous l'article 7.4) ; 12 mois suffisent-ils pour garder la preuve du consentement au nom ; comment décrire dans la DPIA la corrélation de temps qui reste entre un push et le flux public.

### Choix par défaut du 2026-11-02 (e2e de M2-15 à M2-17)

- Une personne dont la ligne publisher a été révoquée peut être vérifiée de nouveau avec le même compte : l'unicité compte × organisation ne vaut que pour les lignes non révoquées. La nouvelle ligne repart sans annonce d'essai ni confirmation ; elle demande une nouvelle annonce d'essai faite après son propre rattachement, puis `trusted_at` (E1).

### Choix par défaut du 2026-11-02 (relecture privacy du code du sprint 3, `docs/legal/m2-23-annonces.md`)

- Le masquage immédiat du nom ne doit pas pouvoir être bloqué par la limite de débit : seau dédié aux signalements « nom publié sans accord » tant que le nom est affiché, corrigé dans M2-23, avant toute exposition à Internet (M1).
- La page publique dit « Informations mises à jour » sans l'heure de la correction (M3).
