# ADR 0005 — Pages publiques : Astro sur le VPS, annonce rendue côté serveur, cimetières statiques

- **Statut** : acceptée (décision du 2026-10-28)
- **Révisé** : 2026-10-28, après la revue privacy (docs/legal/revue-adr-0003-0007.md) et les décisions du fondateur (section 14 du plan)
- **Date** : 2026-10-28
- **Exigences liées** : C3, C4, C5, C6, N5, N8, N9, N13, N16, section 8 du plan, section 12 du plan (risque « faille de confidentialité »), ADR 0003, ADR 0004, ADR 0007

## Contexte

Deux types de pages publiques sont prévues :
- **une page par annonce**, avec un lien court partageable sur WhatsApp (C3). Elle doit disparaître avec l'annonce (C5), et se retirer immédiatement à la demande d'un proche (C6) ;
- **une page par cimetière**, pour le référencement « cimetière musulman + commune ».

La section 8 du plan prévoyait Astro sur Cloudflare Pages, avec des pages d'annonce régénérées par webhook à chaque publication. Les décisions du 2026-10-28 (section 14 du plan) remplacent ce choix. Le risque « nom de défunt indexé, lien partagé qui fuit » est classé critique (section 12 du plan).

Un nom de défunt peut sortir de nos systèmes par des chemins discrets :
- un cache de CDN ou un artefact de build ;
- l'aperçu qu'une messagerie génère en lisant les balises Open Graph, ou toute la page ;
- un robot d'archivage ou d'IA qui suit un lien publié ;
- l'en-tête `Referer` envoyé à un site tiers ;
- une police ou un script chargé chez un tiers, qui apprend la visite ;
- le journal d'accès d'un reverse proxy.

La revue privacy du 2026-10-28 (R2, R6, R7, R12, R14, R24) et les décisions du fondateur qui suivent (section 14 du plan) ont ajouté :
- le masquage immédiat du nom par un proche qui n'a pas le lien secret ;
- un lien de retrait qui ne retire rien à son ouverture ;
- aucun journal d'accès, et aucun CDN ni Cloudflare devant Janaza en V1 ;
- une version sans nom pour les robots ;
- un nom affiché seulement jusqu'au lendemain de la prière (ADR 0003).

## Décision

1. **Un module `/web-public` en Astro, dans son propre conteneur sur le VPS de Janaza** (adaptateur `@astrojs/node` en mode `standalone`, `docs/VERSIONS.md`), derrière le reverse proxy du VPS.
   - Les pages sont statiques par défaut. La page d'annonce est rendue à la demande (`export const prerender = false`), ce que faisait l'ancien mode « hybride ».
   - **Pas de CDN, ni de Cloudflare, ni de proxy hors UE devant ces pages en V1** (décision du fondateur) : le HTML qui porte un nom ne transite par aucun tiers (N8). Les enregistrements DNS des hôtes de Janaza sont en DNS seul, sans le proxy Cloudflare de StageKamp (R12).
   - **Aucun journal d'accès pour les hôtes de Janaza** sur le reverse proxy commun (R12). Un tel journal garderait une adresse IP avec un jeton de retrait, l'identifiant court d'une janaza, la mosquée suivie (par l'accusé de réception) ou la checklist consultée. Le journal d'erreurs du proxy ne recopie ni la ligne de requête ni l'adresse IP (réglage à vérifier en M2-37).
   - Le serveur Astro ne journalise pas les requêtes. L'en-tête `Authorization` n'est jamais journalisé, nulle part.
   - La limite de débit du reverse proxy compte par adresse IP, en mémoire seulement.
2. **Page d'annonce `/{shortId}`.**
   - `shortId` : 10 caractères base62 aléatoires (ADR 0003). Il n'est ni séquentiel, ni dérivé de l'UUID, ni lisible.
   - Le serveur Astro lit l'annonce sur l'API par le réseau interne de Compose, à chaque requête, sans cache. L'API ne renvoie le nom qu'avant `name_expires_at` (ADR 0003, point 4) : Astro ne calcule aucune échéance.
   - Les pages statiques sont préfixées par la langue (`/fr/…`), donc aucune collision avec les identifiants courts.
3. **États de la page** :

   | État de l'annonce (ADR 0003) | Réponse | Contenu |
   | --- | --- | --- |
   | `PUBLISHED` et `now() < expires_at` | 200 | Le nom consenti jusqu'au lendemain de la prière, sinon la formule anonyme ; la mosquée et son adresse, la date, la prière, l'heure estimée, l'inhumation, la langue de la cérémonie. Boutons « Ajouter à mon agenda », « Itinéraire », « Le nom a été publié sans l'accord de la famille » (seulement quand un nom est affiché) et « Demander le retrait ». |
   | `WITHDRAWN` et `now() < expires_at` | 410 | « Cette annonce a été retirée. » Aucun autre détail. |
   | `DRAFT`, `EXPIRED`, après `expires_at`, ou identifiant inconnu | 404 | « Cette annonce n'est plus disponible. » La même page dans tous ces cas, pour ne pas révéler qu'un identifiant a existé. |

   - Pas de commentaire, de réaction ni de compteur (C4).
   - **Deux boutons de signalement, sans compte** (R2) :
     - **« Le nom a été publié sans l'accord de la famille »** crée un signalement `NAME_WITHOUT_CONSENT` et **masque le nom tout de suite** (décision du fondateur). L'annonce reste publiée avec la formule anonyme, les téléphones sont prévenus (ADR 0004, point 8), et le publisher et l'équipe sont notifiés sans nom. Le masquage est définitif (ADR 0003, point 4). Un abus ne fait que rendre une annonce anonyme, ce qui est l'état par défaut.
     - **« Demander le retrait »** crée un signalement `WITHDRAWAL_REQUEST`, traité par l'équipe en moins d'une heure en journée (N9). Le retrait reste manuel : retirer une vraie janaza par erreur empêcherait des fidèles d'y assister.
     - Les deux formulaires passent par la limite de débit des signalements, sans enregistrer l'adresse IP (ADR 0003).
     - Le texte de la page explique la différence entre les deux boutons, en une phrase chacun (ux-designer, M2-29).
   - **Le lien de retrait immédiat** est un autre lien, secret, remis à la famille par le publisher (ADR 0003, R7), de la forme `/retrait/{jeton}`. Il ne figure jamais sur la page publique.
     - **Ouvrir le lien (`GET`) ne change rien.** La page montre la mosquée, la date et la prière, sans nom, et un bouton « Retirer l'annonce » qui envoie un `POST`. Un aperçu de lien ou un scanner ne peut donc rien retirer.
     - Le lien vaut pour une annonce `PUBLISHED`, avant `expires_at`.
     - Le retrait est définitif. Le publisher et l'équipe sont prévenus, sans nom. Le publisher peut publier une nouvelle annonce s'il s'agissait d'une erreur.
     - Après le retrait ou l'expiration, le lien affiche la même page 404 que les autres cas.
4. **En-têtes et contenu de la page d'annonce** :
   - `X-Robots-Tag: noindex, nofollow, noarchive` et la balise `<meta name="robots">` équivalente ;
   - `Cache-Control: no-store` ;
   - `Referrer-Policy: no-referrer` ;
   - une politique CSP stricte : aucun script, police, image ni carte chargés chez un tiers. Les polices, dont celle de l'arabe, sont servies par le VPS. « Itinéraire » est un lien sortant, pas une carte intégrée ;
   - « Itinéraire » est un lien `geo:` ou OpenStreetMap avec les seules coordonnées de la mosquée, jamais l'identifiant court ni la date (R24) ;
   - **aucun nom dans le `<head>`** (`<title>`, `<meta name="description">`, balises Open Graph et Twitter, image d'aperçu), ni dans des données structurées (pas de JSON-LD `Event`), ni dans le texte de partage WhatsApp préparé par le portail (R6). L'aperçu montre seulement « Prière funéraire », la mosquée et la date ;
   - un fichier d'agenda (`.ics`) sans nom dans aucun champ (`SUMMARY`, `DESCRIPTION`, `LOCATION`, `URL`) : « Janaza — <mosquée> ». Le bouton de l'app (M3-11) construit le même titre ;
   - la page n'est pas listée dans le plan du site.

     Le `robots.txt` n'interdit pas la page aux moteurs de recherche : un robot doit pouvoir lire le `noindex`, sinon l'adresse pourrait être indexée sans son contenu à partir d'un lien externe.
   - **Robots qui ne sont pas des moteurs de recherche** (R14) : le `robots.txt` leur interdit tout le site (`CCBot`, `GPTBot`, `ClaudeBot`, `Google-Extended`, `archive.org_bot`, `ia_archiver`…). Ils n'indexent rien, et leur respect de `noindex` n'est pas garanti : cette règle ne coûte rien.
   - **Version sans nom pour les robots** (R14) : quand l'user-agent est celui d'un robot connu (aperçus de Facebook, Telegram, Slack, Discord, LinkedIn, X et WhatsApp ; robots ci-dessus ; moteurs de recherche), la page affiche la formule anonyme à la place du nom.
     - La liste des user-agents est un fichier de configuration, revu à chaque version.
     - C'est une réduction du risque, pas une garantie : un robot qui se fait passer pour un navigateur reçoit la vraie page.
   - L'API répond avec `X-Robots-Tag: noindex` sur toutes ses routes (R14).
5. **Langue** : FR, NL, AR ou TR, selon `Accept-Language` ou le paramètre `?lang=`, avec `dir="rtl"` pour l'arabe (ADR 0008).
6. **Pages cimetières statiques**, générées au build à partir des fichiers YAML de `/content` (ADR 0006). Ce sont les mêmes fichiers que ceux importés par le backend, et le build n'appelle pas l'API.
   - Une page par cimetière et par langue, indexable, listée dans le plan du site.
   - Elles affichent les conditions, la source, la date de vérification et l'avertissement des 180 jours (N10).
   - Elles sont reconstruites à chaque déploiement, puisque tout changement de contenu passe par un déploiement.
   - Aucune donnée personnelle. Elles ne listent et ne lient aucune annonce (R14).
7. **Panne du backend** : les pages statiques restent servies. La page d'annonce renvoie un 503 sobre, sans détail technique.
8. **Pages des liens secrets** : `/retrait/{jeton}` (point 3), `/partage/{jeton}` (page d'installation du partage de checklist, sans script, ADR 0003) et `/desinscription/{jeton}` (ADR 0004).
   - Mêmes en-têtes que la page d'annonce (point 4), limite de débit, et aucun journal (point 1).
   - Ouvrir une de ces pages (`GET`) ne change jamais rien : seule une action explicite (`POST`) agit.
   - Un jeton inconnu ou expiré affiche la même page 404 que les autres cas.

## Alternatives considérées

- **Astro sur Cloudflare Pages, avec une reconstruction par webhook** (plan, section 8) :
  - **Retrait** : un retrait doit être immédiat (C6), alors qu'une reconstruction et l'invalidation du cache prennent des minutes, et peuvent échouer au mauvais moment.
  - **Localisation** : le nom du défunt serait écrit dans des fichiers construits par la CI (GitHub, États-Unis) et stockés chez Cloudflare (États-Unis), hors UE (N8). Il resterait dans les journaux et les artefacts de build bien après J+7.
  - **Expiration** : elle demanderait aussi une reconstruction, au moins toutes les heures.
  - **Maintenance** : c'est un pipeline de plus (webhook, secrets, reprises) pour un développeur seul.
- **Rendre la page d'annonce dans le backend Spring** (Thymeleaf) : un conteneur de moins. Mais il faudrait deux outils de rendu web, puisque les pages cimetières statiques, multilingues et référencées sont plus simples en Astro.
- **Tout rendre côté serveur en Astro** : un seul mode. Les pages cimetières ne survivraient plus à une panne du backend et seraient plus lentes, alors qu'elles changent seulement au déploiement.
- **Angular SSR**, comme le portail : plus de JavaScript envoyé à des familles sur des téléphones modestes, pour des pages presque sans interaction.
- **Cloudflare en proxy devant le VPS**, comme dans StageKamp : il verrait passer le HTML nominatif. Cela demanderait une exception hors UE de plus, que l'ADR 0007 n'accorde pas. Le fondateur l'a exclu pour la V1.
- **« Demander le retrait » comme seul recours sans lien secret** (version initiale) : le nom restait public 8 à 10 heures la nuit pour une famille dont l'accord n'avait pas été demandé, donc sans le lien secret (R2).
- **Retrait immédiat par n'importe quel visiteur** : un retrait par erreur ou par malveillance empêcherait des fidèles d'assister à une vraie janaza. Le masquage du nom, lui, ne fait que revenir à l'état par défaut.
- **Retrait dès l'ouverture du lien (`GET`)** : l'aperçu WhatsApp ou un scanner de liens retirerait l'annonce au moment même où le publisher envoie le lien (R7).
- **Journal d'accès réduit au gabarit de la route, sans IP** (repli proposé par la revue, R12) : il faudrait une configuration de journal propre aux hôtes de Janaza sur le proxy commun, et chaque nouvelle route secrète devrait y être ajoutée. Ne rien journaliser est plus simple et plus sûr.

## Conséquences

- **Avantages** :
  - Le retrait, le masquage et l'expiration s'appliquent à la requête suivante, sans pipeline.
  - Une famille qui n'a pas le lien secret peut masquer le nom la nuit, en un clic.
  - Le nom ne quitte pas le VPS, sauf vers le navigateur de celui qui ouvre le lien, et seulement jusqu'au lendemain de la prière.
  - Aucun jeton, identifiant court ni adresse IP n'est écrit dans un journal d'accès.
  - Un seul module web public, avec un mode de rendu adapté à chaque type de page.
- **Inconvénients** :
  - **Un conteneur Node de plus sur le VPS** : environ 100 Mo de mémoire, à intégrer au dimensionnement de M2-37.
  - **Pas de protection anti-DDoS d'un CDN** : la page d'annonce est limitée en débit par le reverse proxy, et l'API par compte (décision du fondateur). Une protection hors UE demanderait un nouvel ADR. À réévaluer en cas d'attaque.
  - **Pas de journal d'accès** : un incident se diagnostique avec les journaux du backend (routes, sans IP ni jeton) et les métriques.
  - **Plus de boutons que C4 n'en prévoit** : agenda, itinéraire, masquage du nom et demande de retrait, au lieu d'« un seul bouton ». L'esprit de C4 (aucune interaction sociale) est respecté. Le plan est à mettre à jour en section 14.
  - **Masquage abusif** : un visiteur peut rendre anonyme une annonce que la famille voulait nominative. La limite de débit et la file de l'équipe le rendent visible, pas impossible.
  - **Version sans nom pour les robots** : elle dépend d'une liste d'user-agents à tenir à jour, et ne protège pas d'un robot déguisé.
  - **Copies faites par les visiteurs** : ce qu'un visiteur copie ou capture à l'écran échappe à l'effacement. Le site ne peut pas l'empêcher. La politique de confidentialité le dit.
  - **Lien court** : 10 caractères base62 donnent environ 59 bits d'aléa. Sans limite de débit, une recherche exhaustive reste irréaliste. Avec la limite du reverse proxy, elle est exclue.
- **Écarts avec la revue privacy** :
  - R2 : l'équipe ne peut pas remettre un nom masqué (ADR 0003).
  - R7 : le lien vaut pour une annonce `PUBLISHED` seulement, puisque l'état `IN_REVIEW` disparaît (ADR 0003, point 5).
  - R12 : pas de journal d'accès du tout, plutôt que le journal réduit proposé en repli.
