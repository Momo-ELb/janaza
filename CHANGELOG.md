# Changelog

Toutes les évolutions notables du projet. Format inspiré de [Keep a Changelog](https://keepachangelog.com/fr/1.1.0/). Les identifiants renvoient aux tâches de `docs/milestones/M0-M3.md` et aux exigences de `docs/PLAN.md`.

## [Non publié]

### Ajouté

- Monorepo Janaza BE à partir du template StageKamp : arborescence, `CLAUDE.md`, découpage `docs/milestones/M0-M3.md` (M2-01).
- Outils d'IA du projet : caveman v4.0.1 et ponytail v5.3.2 épinglés par SHA, graphify 0.9.95 (hooks et skill), et dix agents spécialisés dans `.claude/agents/` (M2-02).
- Plan de référence `docs/PLAN.md` transcrit du PDF avec ses liens sources ; section 14 complétée par les décisions du fondateur du 2026-10-28 et la vérification des faits (M2-01).
- `docs/VERSIONS.md` et ADR 0001 à 0008, révisés après la revue privacy (M2-03, M2-04).
- Backend Spring Boot 4.1 copié de StageKamp : socle API RFC 9457, vérification des jetons Firebase, base PostGIS ; 209 tests (M2-05).
- Infra locale Compose (Docker et Podman), `bootstrap.sh`, workflows CI épinglés par SHA, garde « noms fictifs » (M2-06, M2-07).
- Harnais e2e Playwright avec faux Firebase et faux FCM, 67 tests (M2-08).
- Inventaires de sources officielles : cimetières bruxellois, règles régionales, rapatriement Maroc et Turquie, subsides (M0-01 à M0-04).
- Revue privacy des ADR 0003, 0004, 0005 et 0007 (`docs/legal/`).

- Schémas JSON du contenu v1 (checklist, cimetière, consulat, autorité) et commande `validateContent`, exécutée à chaque build et dans `content.yml` (M2-11).
- Brouillon FR de la checklist Bruxelles × inhumation et fiches de l'annuaire : 19 communes, intercommunale d'inhumation, cimetières, consulats du Maroc et de Turquie (M1-01, M1-04).
- Tables communes, organisations, cimetières (V2–V4), import du contenu au démarrage (V5, tout ou rien, versionné), API `GET /checklists`, `/organizations`, `/cemeteries`, `/communes`, avec ETag et pagination par curseur ; Kover à 100 % sur les règles de sélection (M2-09 à M2-13).
- Signalements anonymes `POST /reports` (V6, V7) : limites de débit, aucun commentaire dans les journaux, pas de commentaire sur « nom publié sans accord » (M2-14).
- Application mobile Kotlin Multiplatform (Android) : thème accessible AAA, sauvegarde Android désactivée, ressources FR avec clés NL/AR/TR « à traduire », spike RTL concluant sur Android et 16 captures de référence (M3-01, M3-02).
- CI : `mobile.yml`, `content.yml`, garde AR/TR (aucun texte arabe ou turc, ni relecture, enregistré par un commit co-écrit par Claude), image construite depuis la racine avec le contenu et `GIT_COMMIT`.
- e2e de toutes les routes du sprint 2 contre le contenu réel, contrôle des journaux du backend et de PostgreSQL.

- Brouillons FR des checklists Bruxelles × rapatriement Maroc, Turquie et autre pays, avec le résumé du comparatif « pas encore décidé » ; faits non publiés laissés `UNKNOWN` (M1-02).
- Specs du sprint 3 (`docs/specs/M2-15-…` à `M2-23-…`, `sprint-3-schema-et-export.md`), amendement de l'ADR 0003 du 2026-10-31 et relecture privacy des specs P1 à P14 (`docs/legal/sprint-3-specs-annonces.md`).
- Comptes créés à la première requête authentifiée, rôles publisher et admin lus en base à chaque requête, `GET /me`, rattachement d'un compte à un publisher par code d'invitation à usage unique, endpoints admin des publishers, commande `adminCommand`, journal d'audit en ajout seul (V9) ; toutes les routes exigent un jeton sauf la liste des routes publiques (M2-15).
- Communes de Beersel et Wezembeek-Oppem (V8) pour les cimetières bruxellois situés hors de la Région ; `manager` des cimetières porte sa commune et sa région (M2-11b).
- Table `announcement` (V10) : anonymat par défaut, nom seulement avec consentement et seulement à la publication, échéances générées par la base, garde « noms fictifs » hors production (`JANAZA_ENVIRONMENT`) ; `POST /publisher/announcements` réservé aux publishers confirmés et mode essai qui n'écrit aucune annonce (M2-16, M2-17).
- Corrections, report de la date, passage à l'anonymat et retrait par le publisher ou l'équipe ; retrait par un proche avec le lien secret (routes internes à jeton partagé, `GET` sans effet) ; signalement « nom sans accord » qui masque le nom tout de suite ; notifications internes sans nom ni commentaire (V11) (M2-18, M2-19).
- Job horaire de fin d'affichage du nom, d'expiration et de purge (annonces, journal privé de 12 mois, commentaires de signalement, personnes de référence, audit), par lots avec reprise ligne par ligne ; horloge pilotée de l'environnement e2e ; horloge de l'application à la microseconde (M2-20, D-S3-1).
- Flux public `GET /announcements` sans nom, sans identifiant court ni UUID, avec un curseur chiffré (AES-GCM) ; page interne par identifiant court pour Astro (200, 410 retirée, 404 unique) ; journal privé du publisher ; file de relecture a posteriori, file et décisions des signalements, boîtes de notifications de l'équipe et du publisher ; `X-Robots-Tag: noindex` sur toute l'API (M2-21).
- e2e des comptes, des codes d'invitation, des rôles lus en base, de la publication, du mode essai et de la diffusion coupée (M2-15 à M2-17).
- Recette e2e des annonces avec horloge pilotée (fin d'affichage du nom, expiration, report, journal privé, audit) et test canari d'un nom fictif unique dans toutes les réponses, tables et journaux ; e2e de lecture et de modération (M2-23).
- Commande `exportChecklistReview` : une page HTML autonome par checklist pour la relecture des partenaires, avec l'empreinte du fichier et le cadre d'accord (M1-05).

### Corrigé

- Les routes inconnues renvoient le problème `/problems/not-found` de l'API sans détail interne de Spring, et les requêtes rejetées par le pare-feu portent les en-têtes de sécurité (D1, D2).
- Schémas du contenu compatibles avec le mode strict d'ajv (`strictRequired`), résultats de validation inchangés ; `fr_hash` toujours entre guillemets (M2-11b).
- Un champ de type JSON erroné ne masque plus les autres erreurs à la publication ni à la création d'un publisher (D-S3-2) ; une personne révoquée peut être vérifiée de nouveau avec le même compte.
- Revues tech-lead et privacy du code du sprint 3 : limites de débit qui ne se figent plus quand l'horloge recule ; masquage du nom par une famille qui ne peut plus être bloqué par la limite des signalements ; flux public trié sans révéler l'ordre de création ; page publique sans heure de correction ; aucune trace des exceptions annulant une transaction au niveau `TRACE` (M2-23).
- Revue du sprint 2 : les tests du backend ne lisent plus `infra/.env` ; aucune erreur ne porte d'en-tête de cache ; les erreurs par défaut de Spring et ses 5xx ont un type de l'API ; contraintes de tableaux durcies ; un `type` de signalement invalide ne masque plus les autres erreurs (D4) ; PostgreSQL journalise en mode `terse`.

### Supprimé

- Le template Android Studio mono-module de la racine. Il sera remplacé par `/mobile` en Kotlin Multiplatform (M3-01).
