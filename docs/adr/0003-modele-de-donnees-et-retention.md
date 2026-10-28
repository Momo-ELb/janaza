# ADR 0003 — Modèle de données V1 et rétention

- **Statut** : acceptée (décision du 2026-10-28)
- **Date** : 2026-10-28
- **Exigences liées** : A1–A3, B1–B6, C1–C6, D1–D3, E1–E3, F1–F4, N5–N10, N16, section 7 du plan, ADR 0001, 0004, 0006, 0007

## Contexte

La section 7 du plan définit les entités Organization, Publisher, Cemetery, Announcement, Subscription, Checklist, ChecklistShare, Report et AuditLog. Le cœur du système est le flux de publication d'une annonce et son effacement. Le 2026-10-28, le fondateur a choisi l'**anonymat par défaut** : le nom du défunt n'apparaît que si la case de consentement de la famille est cochée.

`CLAUDE.md` ajoute quatre règles :
- `expires_at` et `purged_at` sur toute table qui contient un nom ;
- des rôles publisher et admin portés en base, jamais par le jeton seul ;
- aucun nom, email ni jeton dans les logs ;
- le fuseau `Europe/Brussels` pour toute règle de date.

L'analyse de la section 7 relève sept manques :
1. **La formule anonyme** (« un frère / une sœur de la communauté ») doit s'afficher en FR, NL, AR et TR. Stockée comme texte dans `deceased_display`, elle serait figée dans une langue, et la base ne distinguerait plus une formule d'un nom.
2. **Le lieu de prière et le lieu d'inhumation en texte libre** laisseraient passer une cause de décès, une date de naissance ou une adresse de famille (N5).
3. **La langue et les heures silencieuses sur Subscription** entrent en conflit : une même annonce peut répondre à plusieurs abonnements d'un même compte, qui ne reçoit qu'une notification.
4. **Le compte StageKamp ne stocke pas d'email** (ADR 0006 de StageKamp). Or le repli email (N14) et les notifications aux publishers en demandent un.
5. **L'état d'un ChecklistShare contient des prénoms** (A3 : une étape attribuée à un proche), alors que N6 interdit toute donnée nominative côté serveur pour le parcours des 72 heures.
6. **Le commentaire d'un signalement** peut contenir un nom (« c'est mon père, retirez l'annonce »).
7. **Suivre une mosquée révèle une conviction religieuse probable**, une donnée sensible au sens de l'article 9 du RGPD.

## Décision

### 1. Conventions

Ce sont celles de StageKamp (ADR 0005 de StageKamp) :
- tables au singulier, en snake_case ;
- identifiants `uuid DEFAULT uuidv7()`, sauf pour les référentiels qui ont une clé officielle ou stable : la commune (code REFNIS) et le contenu importé (clé du fichier YAML, ADR 0006) ;
- énumérations en `text` avec contrainte `CHECK` ;
- dates de règle en `date` locale de Bruxelles, instants en `timestamptz` ;
- schéma géré par Flyway seul.

Les règles critiques sont garanties par la base, quel que soit le code qui écrit.

### 2. Entités et colonnes clés

**`commune`** (reprise de StageKamp) : clé REFNIS, noms FR et NL, région. Ajout de `boundary geography(MultiPolygon, 4326)`, issu d'un jeu officiel dont la source et la date sont notées dans la migration (N10). Il sert aux zones d'abonnement (ADR 0004).

**`organization`** (B2–B4, F2) : mosquées, pompes funèbres, communes, intercommunale, consulats.
- `type` : `MOSQUE`, `FUNERAL_HOME`, `COMMUNE`, `INTERCOMMUNALE` ou `CONSULATE`.
- Nom, adresse, `commune_nis`, `region`, `location geography(Point, 4326)`, langues (`text[]`).
- Contact janaza **professionnel** (téléphone, email), garde 24/7, salle de lavage (mosquées).
- Services (`WASHING`, `TRANSPORT`, `REPATRIATION`) et pays de rapatriement (codes ISO 3166-1).
- `managed_by` : `BACKOFFICE` pour les mosquées et les pompes funèbres, saisies dans l'admin avec `verified_at` et `verified_by` ; `CONTENT` pour les autres types, importés du YAML avec une `content_key` unique, leur `source` et leur `verified_at` (ADR 0006). Une contrainte `CHECK` lie le type à `managed_by`.
- Aucun nom de personne sur une fiche publique (N7).

**`cemetery`** (B1, N10), importé du YAML (ADR 0006) :
- clé du fichier, nom, `commune_nis`, gestionnaire, région, adresse, `location` ;
- type de parcelle : `MUSLIM` ou `MULTIFAITH` ;
- conditions : résidents seulement, nombre de concessions obligatoires, durée, linceul (`YES`, `NO`, `UNKNOWN`), orientation ;
- `available_places` facultatif, accompagné de sa propre source et de sa date. Une contrainte `CHECK` impose les trois ensemble ou aucun ;
- `source`, `verified_at`, `withdrawn_at` (fiche retirée du contenu).

**`account`** (D1, N9) : identifiant, `firebase_uid` unique, et :
- `email` facultatif, copié de la revendication `email` vérifiée du jeton. Il sert au repli email et aux notifications des publishers et de l'équipe. Aucun nom ;
- `language` (`FR`, `NL`, `AR` ou `TR`), heures silencieuses `quiet_start` et `quiet_end` (les deux ou aucune), `email_fallback` (vrai par défaut) ;
- `is_admin` (faux par défaut) ;
- `consent_version` et `consented_at` (voir le point 9) ;
- `last_active_on`, comme dans StageKamp.

La langue et les heures silencieuses passent de Subscription à Account (manque 3).

**`publisher`** (D2, E1, N7) :
- `organization_id`, limité aux mosquées et aux pompes funèbres par une clé étrangère composite sur (`id`, `type`). StageKamp utilise déjà ce procédé pour les signalements ;
- `account_id` : unique par organisation, mis à `NULL` si le compte est supprimé ;
- `reference_name` et `reference_phone` : la personne de référence vérifiée (N7) ;
- `verified_at`, `verified_by` (compte admin), `verification_method` (`PHONE_CALL`, `DOCUMENT` ou `IN_PERSON`) ;
- `trusted_at` : posé quand l'équipe approuve sa première annonce (E1) ;
- `expires_at` (vérification + 12 mois), `revoked_at`, `purged_at`.

Un publisher est actif s'il a un compte, s'il n'est pas révoqué et si `now() < expires_at`. Le champ « rôle » du plan devient l'existence de cette ligne active. Un rôle par organisation (modération déléguée) attend la V2.

**`announcement`** (C1–C6, E1, E3, N5) :
- `short_id` : 10 caractères base62 tirés d'un générateur cryptographique, unique, sans lien avec l'UUID (ADR 0005).
- `organization_id` (l'organisation qui publie) ; `publisher_id`, mis à `NULL` si le publisher disparaît.
- `mosque_id` : le lieu de prière, une organisation de type `MOSQUE` (clé composite).
- `prayer_date` (date locale) ; `prayer` (`FAJR`, `DHUHR`, `JUMUA`, `ASR`, `MAGHRIB` ou `ISHA`), avec `JUMUA` seulement un vendredi (`CHECK`) ; `estimated_time` facultatif. L'app ne calcule aucun horaire de prière (N12).
- Inhumation : `burial_kind` (`UNKNOWN`, `CEMETERY` ou `REPATRIATION`), avec `burial_cemetery_key` ou `repatriation_country` selon le cas (`CHECK`).
- `ceremony_language` facultatif, `gender` (`MALE` ou `FEMALE`).
- `consent_name` (faux par défaut) et `deceased_display` (voir le point 4).
- `status` et ses horodatages : `submitted_at`, `published_at`, `corrected_at`, `update_pushed_at`, `withdrawn_at` et `withdrawn_by` (`PUBLISHER`, `TEAM`, `RELATIVE` ou `REVIEW_REJECTED`).
- `withdrawal_token_hash` : empreinte SHA-256 du jeton du lien de retrait remis à la famille (C6). Le jeton lui-même n'est jamais stocké.
- `expires_at` et `purged_at` (voir le point 6).
- **Aucun autre champ de texte libre** (manque 2).

**`subscription`** (C3, D1, D3) :
- `account_id` ;
- `kind` : `ZONE` (`commune_nis` + `radius_m` entre 0 et 20 000) ou `ORGANIZATION` (`organization_id`), avec une contrainte `CHECK` de cohérence ;
- `channel` : `PUSH` ou `EMAIL`, choisi par abonnement (« par mosquée », D3) ;
- un abonnement unique par compte et par commune ou organisation ; au plus 20 par compte, vérifié par l'API.

On ne stocke jamais la position GPS de l'abonné, seulement une commune et un rayon.

**`checklist`** (A1, A2, F1), importée du YAML (ADR 0006) :
- clé (`region`, `destination`), `revision`, statut du fichier, relecteurs et date de relecture (N11), empreinte du fichier source ;
- `content jsonb` : étapes à identifiant stable, chaque étape avec sa région, sa source et sa date de vérification, et ses textes dans les quatre langues avec leur statut de traduction (ADR 0008).

Une ligne porte toutes les langues, au lieu d'une ligne par langue comme dans le plan : c'est un fichier par région × destination.

**`checklist_share`** (A3, N6) :
- `token_hash` : empreinte du jeton opaque de 128 bits du lien ;
- la checklist visée (`region`, `destination`) ;
- `ciphertext` (64 Kio au plus) et `revision`, pour la concurrence optimiste ;
- `created_at`, et `expires_at` fixé à la création à `created_at + 30 jours`, borné par une contrainte `CHECK`.

**L'état est chiffré sur le téléphone** (AES-256-GCM). La clé ne voyage que dans le fragment du lien (`#…`), qui n'est jamais envoyé au serveur. Le serveur ne voit donc ni les prénoms ni les étapes cochées (manque 5). En V1, le lien s'ouvre dans l'app seulement.

**`report`** (B6, C6, F3), repris de StageKamp et élargi :
- cible : exactement une parmi `organization_id`, `cemetery_key` et `announcement_id` (`num_nonnulls(...) = 1`) ;
- `type` : pour une fiche, `WRONG_INFO`, `CLOSED`, `WRONG_CONTACT` ou `OTHER` ; pour une annonce, `WITHDRAWAL_REQUEST`, `NAME_WITHOUT_CONSENT`, `FALSE_ANNOUNCEMENT` ou `WRONG_INFO` ;
- `comment` facultatif (500 caractères au plus), statut, `reviewed_at`, `expires_at`, `purged_at` ;
- anonyme, comme dans StageKamp : ni IP, ni compte.

**`audit_log`** (E3) : voir le point 8.

Les tables de diffusion `device` et `delivery` sont décrites dans l'ADR 0004, la table d'import `content_import` dans l'ADR 0006.

### 3. Rôles portés en base

- À chaque requête authentifiée, le backend vérifie le jeton Firebase (code de StageKamp), puis charge le compte et ses droits **depuis la base** :
  - `is_admin` pour l'équipe ;
  - les lignes `publisher` actives pour les organisations du compte.
- Les revendications personnalisées du jeton sont ignorées.
- Un droit retiré en base prend effet à la requête suivante, sans attendre l'expiration du jeton (une heure au plus).
- `is_admin` ne se pose que par une commande lancée sur le serveur, jamais par l'API.
- Un publisher n'est créé que par un admin, après la vérification manuelle de D2.

### 4. Anonymat par défaut, garanti par la base

- `deceased_display` ne contient **que le nom consenti**. `NULL` veut dire anonyme. Chaque client affiche alors la formule dans la langue du lecteur, à partir de `gender`. La formule n'est jamais stockée.
- `consent_name boolean NOT NULL DEFAULT false`, et la contrainte `CHECK (deceased_display IS NULL OR consent_name)`. Sans la case cochée, aucun code ne peut écrire un nom. C'est vérifié le 2026-10-28 sur l'image `postgis/postgis:18-3.6`.
- Le format du nom est contraint :
  - de 2 à 80 caractères ;
  - des lettres de toute écriture, des espaces, l'apostrophe, le trait d'union et le point ;
  - **aucun chiffre**, donc aucune date de naissance.
- L'API refuse un nom sans consentement (erreur RFC 9457) au lieu de l'effacer en silence.
- Passer du nom à l'anonymat est toujours permis.
- Le formulaire présente la case décochée.

### 5. Machine à états de l'annonce

```mermaid
stateDiagram-v2
  [*] --> DRAFT
  DRAFT --> IN_REVIEW : soumission, publisher sans trusted_at
  DRAFT --> PUBLISHED : soumission, publisher de confiance
  IN_REVIEW --> PUBLISHED : approbation par l'équipe
  IN_REVIEW --> WITHDRAWN : refus de l'équipe, ou retrait
  PUBLISHED --> WITHDRAWN : publisher, équipe ou proche
  DRAFT --> EXPIRED : expires_at atteint
  IN_REVIEW --> EXPIRED : expires_at atteint
  PUBLISHED --> EXPIRED : expires_at atteint
```

- En français : brouillon, en relecture, publié, retiré, expiré. `WITHDRAWN` et `EXPIRED` sont terminaux.
- Une correction (heure, prière, lieu de prière ou d'inhumation) garde le statut `PUBLISHED` et pose `corrected_at`. **La date de prière n'est plus modifiable une fois le brouillon soumis** (déclencheur `BEFORE UPDATE`). Corriger une date demande un retrait puis une nouvelle annonce.
- Les transitions passent par un seul service, couvert à 100 %. La base garantit la cohérence entre le statut et les horodatages (`CHECK`).
- **Une annonce est publique si `status = 'PUBLISHED'` et `now() < expires_at`.** Toute lecture (API, page publique, flux) applique ce filtre et ne dépend pas du passage du job.
- La règle « date dans les 10 prochains jours » est vérifiée par l'API, jamais par un `CHECK` : un `CHECK` qui dépend de l'heure ferait échouer la restauration d'une sauvegarde.

### 6. Expiration et purge

- `expires_at` est une **colonne générée** : `((prayer_date + 7)::timestamp AT TIME ZONE 'Europe/Brussels')`, c'est-à-dire minuit à Bruxelles au début du 7e jour après la date de prière.
  - Elle n'est pas modifiable : PostgreSQL refuse toute écriture dans une colonne générée, et la date de prière est figée (point 5).
  - Les changements d'heure sont gérés par la base. C'est vérifié pour les prières du 2027-03-27 et du 2027-10-24.
  - Une annonce ne survit donc jamais plus de 7 jours après sa prière, même avec un passage horaire en retard d'une heure.
- **Le job horaire** reprend le patron du passage périodique de StageKamp (ADR 0007 de StageKamp) : `@Scheduled`, verrou `pg_try_advisory_xact_lock`, horloge injectée, un passage au démarrage. Pour chaque annonce dont `expires_at` est atteint et `purged_at` est vide, il :
  - passe le statut `DRAFT`, `IN_REVIEW` ou `PUBLISHED` à `EXPIRED` ;
  - met à `NULL` `deceased_display`, `gender` et `withdrawal_token_hash`, et pose `purged_at` ;
  - supprime les lignes `delivery` de l'annonce, après avoir gardé les compteurs agrégés (ADR 0004).
- **Au retrait** (`WITHDRAWN`), la même purge a lieu tout de suite : un nom n'a plus d'usage dans une annonce retirée.
- Une contrainte `CHECK` interdit tout nom, genre ou jeton dans une ligne purgée.
- **Journal privé du publisher** : la ligne purgée reste visible par les publishers de l'organisation (date, prière, mosquée, statut, horodatages), sans nom, pendant **12 mois après la date de prière**. Le job supprime ensuite la ligne.
- Le même job gère aussi les autres échéances, résumées au point 7.

### 7. Rétention par donnée

| Donnée | Table | Durée | Mécanisme |
| --- | --- | --- | --- |
| Nom consenti, genre, jeton de retrait | `announcement` | jusqu'à `expires_at`, ou jusqu'au retrait s'il vient avant | mise à `NULL`, `purged_at` |
| Annonce sans nom (journal privé, C5) | `announcement` | 12 mois après la date de prière | suppression |
| Destinataires et accusés | `delivery` (ADR 0004) | jusqu'à `expires_at` de l'annonce | suppression ; compteurs gardés sur l'annonce |
| Partage de checklist chiffré | `checklist_share` | 30 jours après la création | suppression de la ligne. Pas de `purged_at` : rien ne reste, et le contenu est illisible pour le serveur |
| Commentaire de signalement | `report` | jusqu'à `expires_at` de l'annonce visée ; 90 jours pour une fiche | mise à `NULL`, `purged_at` ; ligne supprimée après 12 mois |
| Personne de référence d'un publisher | `publisher` | jusqu'à la révocation, la suppression du compte ou l'échéance de vérification non renouvelée | mise à `NULL`, `purged_at` ; la ligne pseudonyme reste pour l'audit |
| Journal d'audit | `audit_log` | 12 mois | suppression |
| Compte, email, abonnements, appareils | `account`, `subscription`, `device` | jusqu'à la suppression en 1 tap (N9), ou après une inactivité dont la durée sera fixée par L-01 | suppression en cascade |
| Appareil non vu | `device` | 270 jours, comme dans StageKamp | suppression |

### 8. Journal d'audit

- **Colonnes** :
  - `occurred_at` ;
  - `actor_kind` : `ACCOUNT`, `PUBLISHER`, `RELATIVE_LINK` ou `SYSTEM` ;
  - `actor_id` : UUID sans clé étrangère. Pour un publisher, c'est l'identifiant de la ligne `publisher`, qui survit pseudonyme à la suppression du compte ;
  - `action` : création, soumission, approbation, publication, correction, retrait, expiration, purge, vérification ou révocation d'un publisher, modification d'une fiche ;
  - `target_kind` et `target_id` ;
  - `changed_fields text[]` : les **noms** des champs modifiés, jamais leurs valeurs.
- **Ce qu'il ne contient jamais** : un nom, un email, un jeton, un commentaire ou une adresse IP.
- **Ajout seul** : un déclencheur refuse tout `UPDATE`, et tout `DELETE` d'une ligne de moins de 12 mois.

### 9. Abonnements et article 9 du RGPD

**Suivre une mosquée**, et même avoir un compte dans une app de janaza, rend une conviction religieuse probable : c'est une donnée sensible (article 9). Conséquences :
- **Base légale** : le consentement explicite (article 9.2.a), que N8 prévoit déjà pour les abonnements.
  - Il est demandé à la création du compte, par une case distincte et décochée qui nomme cette inférence.
  - Le texte est versionné (`consent_version`, `consented_at`).
  - Le retirer revient à supprimer ses abonnements ou son compte, en un tap.
- **Les abonnements ne sortent jamais du backend** :
  - ni vers Google : pas de topics FCM (ADR 0004 et 0007) ;
  - ni vers les logs, Sentry, les publishers ou un export ;
  - Brevo ne reçoit que l'email du destinataire et le texte d'un repli (ADR 0004).
- **L'admin ne voit que des agrégats** : le nombre d'abonnés par zone et par mosquée (F4), jamais la liste de qui suit quoi.
- **Les destinataires d'une annonce** (`delivery`) disent qui suit quelle zone ou quelle mosquée : ils sont supprimés à l'expiration de l'annonce.
- La DPIA (L-01) traite ces données comme sensibles.

Le RGPD ne protège pas les personnes décédées (considérant 27). N5 s'applique quand même, par choix de produit, et un nom de défunt peut révéler des données sur ses proches vivants.

## Alternatives considérées

- **Stocker la formule anonyme dans `deceased_display`** (lecture littérale du plan) : figée dans une langue, et la base ne pourrait plus distinguer un nom d'une formule dans sa contrainte de consentement.
- **Une table `deceased` séparée, supprimée à la purge** : une suppression au lieu d'une mise à `NULL`. En contrepartie, une jointure sur chaque lecture, et la contrainte de consentement devient un déclencheur.
- **Chiffrer le nom avec une clé par annonce, détruite à la purge** (effacement cryptographique) : le nom disparaîtrait aussi des sauvegardes. Mais il faut gérer des clés hors de la base. À reconsidérer si la rétention des sauvegardes dépasse 30 jours.
- **Expiration seulement par filtre de lecture, sans purge** : le nom resterait en base indéfiniment, contre C5 et N5.
- **`expires_at` calculé par l'application** : un code fautif ou une mise à jour SQL pourrait le changer. La colonne générée le rend impossible à modifier.
- **Subscription avec langue et heures silencieuses, comme dans le plan** : deux abonnements d'un même compte pourraient demander deux langues pour une seule notification.
- **ChecklistShare en clair** : plus simple d'environ une demi-journée, mais les prénoms des proches et l'avancement des démarches seraient stockés sur le serveur, contre N6.
- **Abonnements gardés sur le téléphone seulement**, avec un envoi de chaque annonce à tous les appareils : aucune donnée de l'article 9 sur le serveur. Mais le repli email (N14) et le canal email (D3) exigent de savoir côté serveur qui devait recevoir l'annonce (ADR 0004).

## Conséquences

- **Avantages** :
  - L'anonymat par défaut, l'âge maximal d'une annonce et l'absence de nom après la purge sont garantis par la base, même en cas de bug de l'API.
  - Aucun champ libre de l'annonce ne peut porter une cause de décès ni une date de naissance.
  - Le serveur ne détient aucune donnée nominative du parcours des 72 heures (N6).
- **Inconvénients** :
  - Une date de prière erronée oblige à retirer l'annonce et à en publier une nouvelle. Les abonnés reçoivent alors deux notifications. Le formulaire du publisher proposera « republier avec une autre date ».
  - Le chiffrement du partage ajoute du code au mobile (M3-06). Un proche sans l'app ne peut pas ouvrir le lien en V1.
  - La première annonce d'un nouveau publisher (E1) peut arriver la nuit, pour une prière le lendemain midi. Le statut `IN_REVIEW` prévient l'équipe tout de suite (email, et push aux appareils des admins). Mais avec un fondateur seul, l'approbation peut arriver trop tard (question au fondateur).
  - L'email des comptes est une donnée de plus en base, chez nous et chez Brevo (ADR 0004, 0007).

### Pré-mortem du 2026-10-28 (skill `the-fool`)

Hypothèse : en juin 2027, la gestion des annonces a échoué. Les causes plausibles, et ce qu'elles changent :

1. **Le nom survit hors de la base.**
   - Risque : un email de repli, un événement d'agenda, l'aperçu WhatsApp d'un lien ou le texte de partage gardent le nom bien après J+7, chez Google, Meta ou dans une boîte mail.
   - **Règle** : le nom n'apparaît que dans l'app et sur la page de l'annonce. L'email de repli, le fichier d'agenda (`.ics`), les balises Open Graph et le texte de partage WhatsApp n'en contiennent pas (ADR 0004 et 0005). Sur l'écran verrouillé, la notification n'affiche qu'une version publique sans nom.
2. **Une restauration ressuscite des annonces.**
   - Risque : une sauvegarde de la veille, restaurée, annule un retrait demandé par une famille (C6) et remet des noms purgés depuis.
   - **Procédure de restauration** (M2-38) : lancer la purge avant de rouvrir le trafic ; comparer chaque annonce encore publiée aux notifications de retrait reçues par l'équipe depuis la date de la sauvegarde.
   - La rétention des sauvegardes est courte et chiffrée. Sa durée, fixée en M2-38, borne la présence des noms dans les sauvegardes et figure dans la DPIA.
3. **Le job horaire s'arrête sans bruit.**
   - Risque : une exception fait annuler chaque passage, et les noms restent en base.
   - Les lectures restent sûres, car elles filtrent sur `expires_at`.
   - Une sonde d'exploitation (M2-38) alerte si une annonce a dépassé `expires_at` depuis plus de 2 heures sans `purged_at`.
   - Le job traite les annonces par lots, pour qu'une ligne en échec ne bloque pas les autres.
4. **Le flux public est aspiré.**
   - Risque : quelqu'un archive chaque jour les annonces nominatives, et l'effacement à J+7 ne sert plus à rien.
   - Parades : limites de débit (`TokenBucket` de StageKamp), aucun historique interrogeable, aucun export.
   - M2-21 décide si le flux par zone exige un compte. Il faut alors des limites compatibles avec le NAT des opérateurs mobiles (ADR 0004).
5. **Une fuite de la base** révélerait une liste d'emails et de mosquées suivies, donc une liste de musulmans de Bruxelles.
   - Parades : minimisation (ni position, ni historique des destinataires), suppression des comptes inactifs, sauvegardes chiffrées, base non exposée sur le réseau.
   - L'impact reste élevé : c'est le premier risque à décrire dans la DPIA.
