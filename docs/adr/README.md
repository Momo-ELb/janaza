# Décisions d'architecture (ADR)

Une décision par fichier, en français, au format de StageKamp : statut, date, exigences liées, contexte, décision, alternatives considérées, conséquences. Un nouvel ADR prend le numéro suivant. Un ADR accepté ne se réécrit pas : on l'amende dans une section datée, ou un nouvel ADR le remplace.

| ADR | Décision | Statut |
| --- | --- | --- |
| [0001](0001-reutilisation-du-template-stagekamp.md) | StageKamp copié et renommé, sans bibliothèque partagée. Les améliorations remontent dans les deux repos. Conteneurs et base séparés sur le VPS commun. | acceptée (2026-10-28) |
| [0002](0002-ecarts-de-stack.md) | Versions de StageKamp plutôt que celles du plan : Spring Boot 4.1, Java 25, PostgreSQL 18 + PostGIS 3.6, Angular 22. minSdk 29, et iOS sans Mac. | acceptée (2026-10-28) |
| [0003](0003-modele-de-donnees-et-retention.md) | Modèle de données V1, rôles en base, anonymat garanti par une contrainte, `expires_at` généré et purge horaire, journal sans nom de 12 mois, article 9. | acceptée (2026-10-28) |
| [0004](0004-diffusion-des-annonces.md) | Push FCM de type data par appareil avec l'identifiant seul, accusés de réception, repli email Brevo après 2 minutes, zones en PostGIS, pas de topics. | acceptée (2026-10-28) |
| [0005](0005-pages-publiques.md) | Astro sur le VPS : page d'annonce rendue côté serveur (`noindex`, `no-store`, sans nom dans les aperçus), pages cimetières statiques. | acceptée (2026-10-28) |
| [0006](0006-contenu-versionne.md) | Checklists, cimetières et consulats en YAML validés en CI et importés au déploiement ; mosquées et pompes funèbres en base. | acceptée (2026-10-28) |
| [0007](0007-firebase-exceptions-hors-ue.md) | Firebase Auth et FCM, seules exceptions hors UE : ce qui arrive chez Google, et ce qui n'y arrive jamais. | acceptée (2026-10-28) |
| [0008](0008-i18n-et-rtl.md) | FR source ; NL en brouillon à relire ; AR et TR fournis seulement par des humains ; statut par clé ; RTL testé en `ar-XB`. | acceptée (2026-10-28) |
