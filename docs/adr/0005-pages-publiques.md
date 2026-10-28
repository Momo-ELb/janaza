# ADR 0005 — Pages publiques : Astro sur le VPS, annonce rendue côté serveur, cimetières statiques

- **Statut** : acceptée (décision du 2026-10-28)
- **Date** : 2026-10-28
- **Exigences liées** : C3, C4, C5, C6, N5, N8, N9, N13, section 8 du plan, section 12 du plan (risque « faille de confidentialité »), ADR 0003, ADR 0004

## Contexte

Deux types de pages publiques sont prévues :
- **une page par annonce**, avec un lien court partageable sur WhatsApp (C3). Elle doit disparaître avec l'annonce (C5), et se retirer immédiatement à la demande d'un proche (C6) ;
- **une page par cimetière**, pour le référencement « cimetière musulman + commune ».

La section 8 du plan prévoyait Astro sur Cloudflare Pages, avec des pages d'annonce régénérées par webhook à chaque publication. Les décisions du 2026-10-28 (section 14 du plan) remplacent ce choix. Le risque « nom de défunt indexé, lien partagé qui fuit » est classé critique (section 12 du plan).

Un nom de défunt peut sortir de nos systèmes par des chemins discrets :
- un cache de CDN ou un artefact de build ;
- l'aperçu qu'une messagerie génère en lisant les balises Open Graph ;
- l'en-tête `Referer` envoyé à un site tiers ;
- une police ou un script chargé chez un tiers, qui apprend la visite.

## Décision

1. **Un module `/web-public` en Astro, dans son propre conteneur sur le VPS de Janaza** (adaptateur `@astrojs/node` en mode `standalone`, `docs/VERSIONS.md`), derrière le reverse proxy du VPS.
   - Les pages sont statiques par défaut. La page d'annonce est rendue à la demande (`export const prerender = false`), ce que faisait l'ancien mode « hybride ».
   - **Pas de CDN ni de proxy hors UE devant ces pages en V1** : le HTML qui porte un nom ne transite par aucun tiers (N8).
2. **Page d'annonce `/{shortId}`.**
   - `shortId` : 10 caractères base62 aléatoires (ADR 0003). Il n'est ni séquentiel, ni dérivé de l'UUID, ni lisible.
   - Le serveur Astro lit l'annonce sur l'API par le réseau interne de Compose, à chaque requête, sans cache.
   - Les pages statiques sont préfixées par la langue (`/fr/…`), donc aucune collision avec les identifiants courts.
3. **États de la page** :

   | État de l'annonce (ADR 0003) | Réponse | Contenu |
   | --- | --- | --- |
   | `PUBLISHED` et `now() < expires_at` | 200 | Formule anonyme ou nom consenti, mosquée et adresse, date, prière, heure estimée, inhumation, langue de la cérémonie. Boutons « Ajouter à mon agenda », « Itinéraire » et « Demander le retrait ». |
   | `WITHDRAWN` et `now() < expires_at` | 410 | « Cette annonce a été retirée. » Aucun autre détail. |
   | `DRAFT`, `IN_REVIEW`, `EXPIRED`, après `expires_at`, ou identifiant inconnu | 404 | « Cette annonce n'est plus disponible. » La même page dans tous ces cas, pour ne pas révéler qu'un identifiant a existé. |

   - Pas de commentaire, de réaction ni de compteur (C4).
   - « Demander le retrait » crée un signalement `WITHDRAWAL_REQUEST`, traité par l'équipe en moins d'une heure en journée (N9).
   - Le lien de retrait **immédiat** est un autre lien, secret, remis à la famille par le publisher (ADR 0003). Il ne figure jamais sur la page publique.
4. **En-têtes et contenu de la page d'annonce** :
   - `X-Robots-Tag: noindex, nofollow, noarchive` et la balise `<meta name="robots">` équivalente ;
   - `Cache-Control: no-store` ;
   - `Referrer-Policy: no-referrer` ;
   - une politique CSP stricte : aucun script, police, image ni carte chargés chez un tiers. Les polices, dont celle de l'arabe, sont servies par le VPS. « Itinéraire » est un lien sortant, pas une carte intégrée ;
   - **aucun nom dans les balises Open Graph**, le `<title>` ni le texte de partage WhatsApp préparé par le portail. L'aperçu montre seulement « Prière funéraire », la mosquée et la date ;
   - un fichier d'agenda (`.ics`) sans nom : « Janaza — <mosquée> » ;
   - la page n'est pas listée dans le plan du site.

     Le `robots.txt` ne l'interdit pas : un robot doit pouvoir lire le `noindex`, sinon l'adresse pourrait être indexée sans son contenu à partir d'un lien externe.
5. **Langue** : FR, NL, AR ou TR, selon `Accept-Language` ou le paramètre `?lang=`, avec `dir="rtl"` pour l'arabe (ADR 0008).
6. **Pages cimetières statiques**, générées au build à partir des fichiers YAML de `/content` (ADR 0006). Ce sont les mêmes fichiers que ceux importés par le backend, et le build n'appelle pas l'API.
   - Une page par cimetière et par langue, indexable, listée dans le plan du site.
   - Elles affichent les conditions, la source, la date de vérification et l'avertissement des 180 jours (N10).
   - Elles sont reconstruites à chaque déploiement, puisque tout changement de contenu passe par un déploiement.
   - Aucune donnée personnelle.
7. **Panne du backend** : les pages statiques restent servies. La page d'annonce renvoie un 503 sobre, sans détail technique.

## Alternatives considérées

- **Astro sur Cloudflare Pages, avec une reconstruction par webhook** (plan, section 8) :
  - **Retrait** : un retrait doit être immédiat (C6), alors qu'une reconstruction et l'invalidation du cache prennent des minutes, et peuvent échouer au mauvais moment.
  - **Localisation** : le nom du défunt serait écrit dans des fichiers construits par la CI (GitHub, États-Unis) et stockés chez Cloudflare (États-Unis), hors UE (N8). Il resterait dans les journaux et les artefacts de build bien après J+7.
  - **Expiration** : elle demanderait aussi une reconstruction, au moins toutes les heures.
  - **Maintenance** : c'est un pipeline de plus (webhook, secrets, reprises) pour un développeur seul.
- **Rendre la page d'annonce dans le backend Spring** (Thymeleaf) : un conteneur de moins. Mais il faudrait deux outils de rendu web, puisque les pages cimetières statiques, multilingues et référencées sont plus simples en Astro.
- **Tout rendre côté serveur en Astro** : un seul mode. Les pages cimetières ne survivraient plus à une panne du backend et seraient plus lentes, alors qu'elles changent seulement au déploiement.
- **Angular SSR**, comme le portail : plus de JavaScript envoyé à des familles sur des téléphones modestes, pour des pages presque sans interaction.
- **Cloudflare en proxy devant le VPS**, comme dans StageKamp : il verrait passer le HTML nominatif. Cela demanderait une exception hors UE de plus, que l'ADR 0007 n'accorde pas.

## Conséquences

- **Avantages** :
  - Le retrait et l'expiration s'appliquent à la requête suivante, sans pipeline.
  - Le nom ne quitte pas le VPS, sauf vers le navigateur de celui qui ouvre le lien.
  - Un seul module web public, avec un mode de rendu adapté à chaque type de page.
- **Inconvénients** :
  - **Un conteneur Node de plus sur le VPS** : environ 100 Mo de mémoire, à intégrer au dimensionnement de M2-37.
  - **Pas de protection anti-DDoS d'un CDN** : la page d'annonce est limitée en débit par le reverse proxy. Une protection hors UE demanderait un nouvel ADR.
  - **Copies faites par les visiteurs** : ce qu'un visiteur copie ou capture à l'écran échappe à l'effacement. Le site ne peut pas l'empêcher. La politique de confidentialité le dit.
  - **Lien court** : 10 caractères base62 donnent environ 59 bits d'aléa. Sans limite de débit, une recherche exhaustive reste irréaliste. Avec la limite du reverse proxy, elle est exclue.
