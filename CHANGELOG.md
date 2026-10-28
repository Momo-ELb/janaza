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

### Corrigé

- Les routes inconnues renvoient le problème `/problems/not-found` de l'API sans détail interne de Spring, et les requêtes rejetées par le pare-feu portent les en-têtes de sécurité (D1, D2).

### Supprimé

- Le template Android Studio mono-module de la racine. Il sera remplacé par `/mobile` en Kotlin Multiplatform (M3-01).
