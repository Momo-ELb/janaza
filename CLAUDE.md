# Janaza BE

Janaza BE (nom de travail) est une app mobile, Android d'abord. Elle guide les familles musulmanes de Belgique dans les 72 heures qui suivent un décès, cartographie les lieux d'inhumation adaptés et diffuse les annonces de prières funéraires (janaza) publiées par des mosquées et des pompes funèbres vérifiées. Elle est développée par une seule personne, qui porte aussi StageKamp.

**Source de vérité : `docs/PLAN.md`.** En cas de doute, le plan prime. Si une exigence est ambiguë, ajouter la question en section 14 du plan, puis avancer sur ce qui est clair.

## État actuel

- Sprints 1 et 2 terminés (socle, référentiels, contenu, import, API de lecture, signalements, squelette mobile et spike RTL). Prochain : sprint 3 (annonces sans diffusion) de `docs/milestones/M0-M3.md`, où se trouvent aussi le découpage en demi-journées (DJ) et les points de revue à reprendre.
- Dépôt GitHub privé : `Momo-ELb/janaza`. Chaque push demande l'accord du fondateur.
- Rythme : environ 5 DJ par semaine. Lancement public à Bruxelles seule le 31 mai 2027, après une bêta fermée du 22 mars au 14 mai.
- Template : le monorepo StageKamp (`~/AndroidStudioProjects/StageKamp`). **Ne rien réinventer qui existe déjà là-bas** : copier, renommer (`be.mazipro.stagekamp` → `be.mazipro.janaza`), et faire remonter les améliorations dans les deux repos (ADR 0001).
- Poste de dev sous Linux, sans Mac, avec Podman (pas Docker). Pas de cible iOS avant M5.
- Versions figées : `docs/VERSIONS.md`. Décisions d'architecture : `docs/adr/`.

## Structure du monorepo

- `/mobile` : Kotlin Multiplatform + Compose Multiplatform (modules `shared` et `androidApp`). applicationId `be.mazipro.janaza`.
- `/backend` : Kotlin + Spring Boot. API, job horaire d'expiration et de purge, import du contenu.
- `/web-admin` : workspace Angular avec deux apps, `publisher` (formulaire d'annonce, journal) et `admin` (fiches, modération, publishers).
- `/web-public` : Astro sur le VPS. Pages d'annonce rendues côté serveur (`noindex`) et pages cimetières statiques.
- `/content` : checklists YAML (une par région × destination), fiches cimetières et consulats, schéma JSON, `CHANGELOG.md` du contenu.
- `/infra` : Compose (Docker et Podman) et scripts.
- `/e2e` : tests de bout en bout Playwright (API et navigateur).
- `/docs` : `PLAN.md`, `VERSIONS.md`, `adr/`, `specs/`, `milestones/`, `legal/`, `sources/`.

## Règles non négociables

- **L'utilisateur est en deuil, souvent la nuit, parfois sans parler FR ni NL.** Chaque écran du parcours se lit en 5 secondes : police grande par défaut, contraste AAA, boutons d'appel de 56 dp minimum, utilisable d'une main, RTL complet pour l'arabe (N2, N3).
- **Sobriété** : pas de publicité, pas de gamification, aucune offre commerciale ni rien à vendre à une famille. Les seules notifications sont les annonces auxquelles l'utilisateur s'est abonné et les rappels d'étapes qu'il a cochées (N1).
- **Neutralité** : l'app n'arbitre aucune question de rite ou de calendrier. Elle relaie ce que publient les mosquées et pompes funèbres, et renvoie les questions de rite vers la mosquée choisie (N12).
- **Défunt** (N5) :
  - nom publié uniquement avec le consentement explicite du proche, **anonyme par défaut** (« un frère / une sœur de la communauté ») ;
  - jamais de cause de décès, de photo ni de date de naissance ;
  - nom consenti affiché jusqu'au lendemain de la prière, puis effacé ; annonce anonyme jusqu'à J+7, puis effacée ; journal privé du publisher sans nom pendant 12 mois ;
  - un proche peut faire masquer le nom immédiatement ; un nom ne s'ajoute jamais après la publication ;
  - le nom n'apparaît jamais dans une notification, un email, un agenda, un aperçu de lien ni un journal. Seules l'app et la page d'annonce l'affichent (liste fermée de l'ADR 0003).
- **Famille** (N6) : aucune donnée nominative côté serveur pour le parcours des 72 heures. L'état de la checklist reste sur le téléphone, exclu de toute sauvegarde Android. Le partage est chiffré sur le téléphone, s'ouvre dans l'app seulement en V1, et expire après 30 jours.
- **Publishers** (N7) : nom de l'organisation, contact professionnel, personne de référence vérifiée ; aucune donnée sur les fidèles. Les rôles publisher et admin sont portés en base, jamais par le token seul. Un publisher ne publie qu'après l'annonce test faite avec l'équipe lors de sa vérification (E1).
- **Rétention** : colonnes `expires_at` et `purged_at` sur toute table qui contient un nom, sauf les exceptions de l'ADR 0003 (`account`, supprimé après 12 mois d'inactivité, et contacts professionnels des fiches). Aucun log ne contient un nom de défunt, de famille, un email ou un token (N16). Pas de journal d'accès pour les hôtes de Janaza (ADR 0005).
- **Push** : message FCM de type data avec l'identifiant de l'annonce seulement et un `ttl` fixe. L'app récupère le contenu sur l'API et construit une notification sans le nom. Aucun nom de défunt n'est envoyé à Google (ADR 0004).
- **Mesure d'usage** : aucune sans accord explicite dans l'app, et seulement des compteurs anonymes sans identifiant d'appareil (N1, F4).
- **Règles encodées** (N10, N11) : chaque règle (délai, document, condition d'un cimetière) porte sa région, sa source (URL ou interlocuteur) et sa date de vérification. Au-delà de 180 jours, elle s'affiche avec un avertissement. Une checklist est relue par au moins une pompe funèbre et une mosquée partenaires avant publication.
- **Données fictives uniquement** en dev, en test et en staging, avec des noms manifestement factices (`Fictif …`, vérifié par `infra/ci/check-fictitious-names.sh`). Aucun outil d'IA, Claude Code compris, ne lit de données réelles de défunts, de familles ou de comptes. Une sauvegarde réelle n'est restaurée que sur le VPS, dans un conteneur isolé, jamais sur un poste de développement.
- **Traductions** : Claude Code écrit le FR. Il peut proposer un brouillon NL marqué « à relire ». Il n'écrit **jamais** d'arabe ni de turc : il crée les clés avec le statut « à traduire », et des relecteurs humains fournissent le texte. Le RTL se teste avec la pseudo-locale `ar-XB`.
- **Diffusion des annonces** activée seulement quand la modération et l'expiration sont testées de bout en bout (M2-23).
- Pas de secrets dans le repo : `.env.example` + variables d'environnement.
- Déploiements en journée uniquement, rollback en une commande (N13). Aucun déploiement, push git ni création de ressource externe sans accord explicite du fondateur.

## Conventions

- Langues :
  - code, commits, PR et commentaires en anglais ;
  - commits au format Conventional Commits (`feat(announcements): …`, `content(bxl): …`) ;
  - UI en FR, NL, AR, TR ;
  - documentation produit en français.
- Chaînes d'UI : uniquement dans les ressources par langue, jamais en dur.
- API :
  - OpenAPI 3 généré depuis le code ;
  - routes sous `/api/v1` ;
  - pagination par curseur ;
  - erreurs au format RFC 9457 ;
  - endpoints publics en lecture sans authentification, endpoints publisher et admin avec rôle vérifié côté serveur.
- Base de données :
  - migrations Flyway uniquement, jamais `ddl-auto` ;
  - identifiants UUID v7 (`uuidv7()`) ;
  - PostGIS pour la géographie ;
  - fuseau `Europe/Brussels` pour toute règle de date.
- Contenu : un fichier YAML par région × destination, validé par le schéma JSON en CI. Chaque étape porte `source`, `verified_at` et `reviewed_by`. Les décisions de contenu vont dans `content/CHANGELOG.md`.
- Mobile : MVI ou MVVM simple, un par écran. Domaine et appels API dans `shared`. Thème avec une échelle typographique accessible. Tests de rendu RTL sur les écrans des 72 heures et des annonces.
- Qualité : ktlint + detekt, ESLint + Prettier. La CI bloque la PR si les tests ou le lint échouent.
- Reprendre les identifiants d'exigences du plan (A1, C5, N10…) dans les commits, les specs et les noms de tests.

## Méthode

- Livrer par petits incréments vérifiables, dans l'ordre de `docs/milestones/M0-M3.md`. Aucune tâche ne dépasse une demi-journée.
- Une décision d'architecture = un ADR court dans `docs/adr/NNNN-titre.md` (contexte, décision, alternatives, conséquences).
- Chaque feature arrive avec ses tests et une entrée dans `CHANGELOG.md`. Les règles d'expiration, d'anonymisation et de sélection de checklist ont une couverture de 100 %.

## Agents spécialisés

Les rôles sont définis dans `.claude/agents/` :
- **Conception** : `architect`, `ux-designer`.
- **Développement** : `backend-dev`, `frontend-dev`, `mobile-dev`.
- **Qualité et revue** : `tester`, `tech-lead`.
- **Exploitation et conformité** : `devops`, `privacy-officer`.
- **Contenu** : `content-researcher`.

La session principale joue le lead :
1. Elle découpe la tâche et écrit le contrat dans `docs/specs/`.
2. Elle lance les rôles, en parallèle (dans des worktrees quand leurs fichiers se recouvrent).
3. Elle intègre le travail et tient à jour `CHANGELOG.md` et `docs/milestones/`.

À respecter :
- Une revue `tech-lead` avant chaque PR non triviale.
- Un passage par `privacy-officer` pour toute fonctionnalité qui touche un nom, le consentement, un compte ou le push.
- Des tests de bout en bout avec Playwright dans `e2e/`.

## Outils d'IA : caveman, ponytail, graphify

Mêmes versions que StageKamp, auditées le 2026-10-25 : caveman v4.0.1 et ponytail v5.3.2 épinglés par SHA de commit (marketplace `stagekamp-tools` dans `.claude/settings.json`), graphify 0.9.95 :
- **graphify** : graphe de connaissances du dépôt dans `graphify-out/`, ignoré par git. Le code est analysé localement (AST). `GRAPHIFY_BACKEND=off` empêche tout fournisseur cloud. `.graphifyignore` exclut les secrets et les clés de test. Après une modification du code : `graphify update .`
- **caveman** : réponses de chat courtes. Ne s'applique pas aux documents du dépôt (ADR, specs, `docs/legal/`, CHANGELOG, commits et PR), qui restent rédigés en phrases complètes.
- **ponytail** : la solution la plus simple qui marche. **Les règles de ce fichier priment** : tests, ADR, validation aux frontières, sécurité, RGPD, accessibilité et RTL ne sont jamais rognés.

## Décisions prises (détail en section 14 du plan)

- Rythme pleine vitesse ; lancement à Bruxelles seule ; nom du défunt anonyme par défaut (2026-10-28).
- Versions de StageKamp : Spring Boot 4.1, Java 25, PostgreSQL 18 + PostGIS 3.6, Angular 22, minSdk 29.
- Push par appareil (FCM HTTP v1, data seulement) avec repli email Brevo ; pages publiques Astro sur le VPS.
- Firebase Auth, FCM et Sentry : exceptions hors UE documentées (ADR 0007). Ni CDN, ni Cloudflare, ni Grafana Cloud en V1.
- Première annonce (E1) : annonce test pendant l'appel de vérification, puis diffusion immédiate avec relecture a posteriori. Report de la prière possible vers une date plus tardive, dans les 10 jours (ADR 0003).
- Notifications sans nom ; nom affiché jusqu'au lendemain de la prière ; masquage immédiat sur signalement d'un proche ; compteurs d'usage seulement avec accord explicite.

## Commandes

```bash
infra/bootstrap.sh                   # Stack locale : PostgreSQL 18 + PostGIS (5433) et backend (8081) ; crée infra/.env
infra/bootstrap.sh --e2e             # Même stack + faux serveur de clés Firebase et faux FCM (8091)
cd backend && ./gradlew build        # Compilation, ktlint, detekt et tests (Testcontainers, image PostGIS de prod)
cd backend && ./gradlew ktlintFormat # Corrige le style avant de committer
cd backend && ./gradlew bootRun      # Backend local sur la base de infra/ (lit infra/.env)
cd e2e && npm ci && npx playwright install chromium && npm run lint && npm test   # Tests de bout en bout
infra/ci/check-fictitious-names.sh   # Garde « noms fictifs » (--self-test pour son autotest)
cd infra && podman-compose -f compose.yaml -f compose.e2e.yaml down              # Arrête la stack (garde le volume)
graphify update .                    # Met à jour le graphe de connaissances après une modification du code
```

Avec Podman au lieu de Docker, Testcontainers et Compose ont besoin du socket Podman :

```bash
systemctl --user enable --now podman.socket
export DOCKER_HOST=unix://$XDG_RUNTIME_DIR/podman/podman.sock
export TESTCONTAINERS_RYUK_DISABLED=true
```

La stack Janaza (5433, 8081, 8091) tourne à côté de celle de StageKamp (5432, 8080, 8090). `bootstrap.sh` refuse les ports de StageKamp et refuse de recréer le backend pendant un e2e. Le setup e2e vérifie qu'il vise bien la base `janaza` et l'API « Janaza API » avant de nettoyer quoi que ce soit.

## graphify

This project has a knowledge graph at graphify-out/ with god nodes, community structure, and cross-file relationships.

Rules:
- When graphify-out/graph.json exists, run `graphify query "<question>"` before your first grep, search or source-file read for a codebase question, and put this rule in every subagent prompt that explores code. Read raw files only for lines the graph or an earlier read already located. Use `graphify path "<A>" "<B>"` for relationships and `graphify explain "<concept>"` for focused concepts. These return a scoped subgraph, usually much smaller than GRAPH_REPORT.md or raw grep output.
- If graphify-out/wiki/index.md exists, use it for broad navigation instead of raw source browsing.
- Read graphify-out/GRAPH_REPORT.md only for broad architecture review or when query/path/explain do not surface enough context.
- After modifying code, run `graphify update .` to keep the graph current (AST-only, no API cost).
- A committed graphify-out/graph.json is rewritten whole on every build, so a large diff to it in a pull request is expected. Do not flag it as churn or suggest skipping the graph rebuild or its hooks.
