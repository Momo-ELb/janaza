# Décisions d'architecture (ADR)

Une décision par fichier, en français, au format de StageKamp : statut, date, exigences liées, contexte, décision, alternatives considérées, conséquences. Un nouvel ADR prend le numéro suivant. Un ADR accepté ne se réécrit pas : on l'amende dans une section datée, ou un nouvel ADR le remplace.

Exception : les ADR 0003, 0004, 0005 et 0007 ont été révisés en place le 2026-10-28, avant la clôture de M2-04 et avant tout code, après la revue privacy (`docs/legal/revue-adr-0003-0007.md`) et les décisions du fondateur (section 14 du plan). Chacun porte une ligne « Révisé » sous son statut, et liste ses écarts avec la revue dans ses conséquences.

| ADR | Décision | Statut |
| --- | --- | --- |
| [0001](0001-reutilisation-du-template-stagekamp.md) | StageKamp copié et renommé, sans bibliothèque partagée. Les améliorations remontent dans les deux repos. Conteneurs et base séparés sur le VPS commun. | acceptée (2026-10-28) |
| [0002](0002-ecarts-de-stack.md) | Versions de StageKamp plutôt que celles du plan : Spring Boot 4.1, Java 25, PostgreSQL 18 + PostGIS 3.6, Angular 22. minSdk 29, et iOS sans Mac. | acceptée (2026-10-28) |
| [0003](0003-modele-de-donnees-et-retention.md) | Modèle de données V1, rôles en base, anonymat garanti par la base. Nom affiché jusqu'au lendemain de la prière, masquable tout de suite par un proche, jamais ajouté après la publication. Annonce d'essai pour la première annonce (E1), report de date borné, `name_expires_at` et `expires_at` générés, purge horaire, journal sans nom de 12 mois, comptes inactifs supprimés après 12 mois, compteurs F4 avec accord, article 9. | acceptée (2026-10-28), révisée (2026-10-28), amendée (2026-10-29) |
| [0004](0004-diffusion-des-annonces.md) | Push FCM de type data par appareil avec l'identifiant seul et un `ttl` fixe, notification toujours sans nom, accusés de réception, repli email Brevo sans nom de défunt ni de mosquée avec désinscription en un clic, retrait signalé aux téléphones, zones en PostGIS, pas de topics. | acceptée (2026-10-28), révisée (2026-10-28) |
| [0005](0005-pages-publiques.md) | Astro sur le VPS, sans CDN ni journal d'accès : page d'annonce rendue côté serveur (`noindex`, `no-store`, sans nom dans le `<head>` ni pour les robots), masquage du nom par un proche, lien de retrait qui n'agit que par `POST`, pages cimetières statiques. | acceptée (2026-10-28), révisée (2026-10-28) |
| [0006](0006-contenu-versionne.md) | Checklists, cimetières et consulats en YAML validés en CI et importés au déploiement ; mosquées et pompes funèbres en base. | acceptée (2026-10-28), amendée (2026-10-29) |
| [0007](0007-firebase-exceptions-hors-ue.md) | Firebase Auth et FCM, exceptions hors UE ; Sentry, société américaine, exception encadrée et nettoyée ; ni Grafana Cloud ni Cloudflare. Rien vers Firebase avant le consentement, aucune sauvegarde Android, suppression chez Google garantie par le serveur. | acceptée (2026-10-28), révisée (2026-10-28) |
| [0008](0008-i18n-et-rtl.md) | FR source ; NL en brouillon à relire ; AR et TR fournis seulement par des humains ; statut par clé ; RTL testé en `ar-XB`. | acceptée (2026-10-28), amendée (2026-10-29) |
