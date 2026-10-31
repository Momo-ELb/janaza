# ADR 0003 — Modèle de données V1 et rétention

- **Statut** : acceptée (décision du 2026-10-28)
- **Révisé** : 2026-10-28, après la revue privacy (docs/legal/revue-adr-0003-0007.md) et les décisions du fondateur (section 14 du plan)
- **Date** : 2026-10-28
- **Exigences liées** : A1–A3, B1–B6, C1–C6, D1–D3, E1–E3, F1–F4, N1, N5–N10, N16, section 7 du plan, ADR 0001, 0004, 0005, 0006, 0007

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

Le même jour, la revue privacy (`docs/legal/revue-adr-0003-0007.md`, constats R1 à R24) a relevé les chemins par lesquels un nom ou une donnée d'abonné pouvait encore sortir de la base ou survivre à son échéance. Les décisions du fondateur qui y répondent (section 14 du plan) changent aussi le modèle :
- la première annonce relue d'un publisher est une **annonce d'essai fictive**, faite avec l'équipe pendant la vérification. Ses vraies annonces sont ensuite publiées tout de suite et relues après (E1) ;
- la date de prière peut être **reportée à plus tard**, dans la limite de 10 jours ;
- le nom consenti s'affiche **jusqu'au lendemain de la prière**. L'annonce reste ensuite anonyme jusqu'à J+7, puis elle est effacée ;
- un proche peut **masquer le nom tout de suite**, sans attendre l'équipe ;
- les checklists commencées et terminées sont comptées **seulement avec l'accord explicite** de la personne (F4).

## Décision

### 1. Conventions

Ce sont celles de StageKamp (ADR 0005 de StageKamp) :
- tables au singulier, en snake_case ;
- identifiants `uuid DEFAULT uuidv7()`, sauf pour les référentiels qui ont une clé officielle ou stable : la commune (code REFNIS) et le contenu importé (clé du fichier YAML, ADR 0006) ;
- énumérations en `text` avec contrainte `CHECK` ;
- dates de règle en `date` locale de Bruxelles, instants en `timestamptz` ;
- schéma géré par Flyway seul.

Les règles critiques sont garanties par la base, quel que soit le code qui écrit.

**Une violation ne recopie jamais une valeur** (R4). Quand une contrainte refuse une ligne, PostgreSQL met toute la ligne dans le détail de l'erreur (`Failing row contains (…)`), nom compris. C'est vérifié le 2026-10-28 sur l'image `postgis/postgis:18-3.6`. Une violation de contrainte est un événement attendu, puisque les règles sont garanties par la base. Donc :
- l'URL JDBC contient `logServerErrorDetail=false` (propriété du pilote PostgreSQL, à vérifier avec la version figée, comme dans StageKamp) ;
- PostgreSQL tourne avec `log_error_verbosity = terse` et `log_parameter_max_length_on_error = 0`, sans `log_statement = all` ;
- le gestionnaire des exceptions inattendues répond un 500 RFC 9457 sans détail, et ne journalise que la classe, le `SQLState` et le nom de la contrainte ;
- les déclencheurs lèvent des erreurs sans valeur (`RAISE EXCEPTION 'name cannot be added after publication'`) ;
- une réponse 400 ne recopie jamais la valeur reçue, nom compris ;
- le `toString()` des objets qui portent un nom masque ce nom, dans le backend comme dans l'app : les rapports de plantage d'Android vitals partent chez Google (ADR 0007) ;
- en production, aucun journal `DEBUG` ou `TRACE` pour Spring Web, Jackson, Hibernate (`org.hibernate.orm.jdbc.bind`) ni Spring Security.

Un test provoque chaque contrainte et chaque déclencheur d'`announcement` avec un nom fictif. Il vérifie que ce nom n'apparaît ni dans les journaux, ni dans la réponse, ni dans l'événement reçu par le faux Sentry.

### 2. Entités et colonnes clés

**`commune`** (reprise de StageKamp) : clé REFNIS, noms FR et NL, région. Ajout de `boundary geography(MultiPolygon, 4326)`, issu d'un jeu officiel dont la source et la date sont notées dans la migration (N10). Il sert aux zones d'abonnement (ADR 0004).

**`organization`** (B2–B4, F2) : mosquées, pompes funèbres, communes, intercommunale, consulats.
- `type` : `MOSQUE`, `FUNERAL_HOME`, `COMMUNE`, `INTERCOMMUNALE` ou `CONSULATE`.
- Nom, adresse, `commune_nis`, `region`, `location geography(Point, 4326)`, langues (`text[]`).
- Contact janaza **professionnel** (téléphone, email), garde 24/7, salle de lavage (mosquées).
- Services (`WASHING`, `TRANSPORT`, `REPATRIATION`) et pays de rapatriement (codes ISO 3166-1).
- `managed_by` : `BACKOFFICE` pour les mosquées et les pompes funèbres, saisies dans l'admin avec `verified_at` et `verified_by` ; `CONTENT` pour les autres types, importés du YAML avec une `content_key` unique, leur `source` et leur `verified_at` (ADR 0006). Une contrainte `CHECK` lie le type à `managed_by`.
- Aucun nom de personne sur une fiche publique (N7). Les contacts sont traités au point 7 (exception à la règle de rétention).

**`cemetery`** (B1, N10), importé du YAML (ADR 0006) :
- clé du fichier, nom, `commune_nis`, gestionnaire, région, adresse, `location` ;
- type de parcelle : `MUSLIM` ou `MULTIFAITH` ;
- conditions : résidents seulement, nombre de concessions obligatoires, durée, linceul (`YES`, `NO`, `UNKNOWN`), orientation ;
- `available_places` facultatif, accompagné de sa propre source et de sa date. Une contrainte `CHECK` impose les trois ensemble ou aucun ;
- `source`, `verified_at`, `withdrawn_at` (fiche retirée du contenu).

**`account`** (D1, N9) : identifiant, `firebase_uid` unique, et :
- `email` facultatif, copié de la revendication `email` vérifiée du jeton **seulement** pour un publisher, un admin, ou un compte qui a le repli activé ou un abonnement en canal email (R10). Il est mis à `NULL` dès que ces conditions cessent. Aucun nom ;
- `language` (`FR`, `NL`, `AR` ou `TR`), heures silencieuses `quiet_start` et `quiet_end` (les deux ou aucune), `email_fallback` (vrai par défaut, annoncé dans le consentement du point 9, et coupé en un clic depuis chaque email, ADR 0004) ;
- `is_admin` (faux par défaut) ;
- `consent_version` et `consented_at` (voir le point 9) ;
- `last_active_on`, comme dans StageKamp, et `inactivity_warned_at` (point 7).

La langue et les heures silencieuses passent de Subscription à Account (manque 3).

**`publisher`** (D2, E1, N7) :
- `organization_id`, limité aux mosquées et aux pompes funèbres par une clé étrangère composite sur (`id`, `type`). StageKamp utilise déjà ce procédé pour les signalements ;
- `account_id` : unique par organisation, mis à `NULL` si le compte est supprimé ;
- `reference_name` et `reference_phone` : la personne de référence vérifiée (N7) ;
- `verified_at`, `verified_by` (compte admin), `verification_method` (`PHONE_CALL`, `DOCUMENT` ou `IN_PERSON`) et la référence publique de l'organisation (numéro BCE, publication au Moniteur belge) : `verification_kind` (`BCE` ou `MONITEUR`) et `verification_number` (10 chiffres), au lieu du texte libre `verification_reference` de la première version (amendement du 2026-10-31, P3) ;
- `test_announcement_at` : l'heure de l'annonce d'essai faite avec l'équipe pendant la vérification (E1, point 5) ;
- `trusted_at` : posé par l'équipe à la fin de la vérification, après l'annonce d'essai. La contrainte `CHECK (trusted_at IS NULL OR test_announcement_at IS NOT NULL)` l'impose ;
- `expires_at` (vérification + 12 mois), `revoked_at`, `purged_at`.

**La vérification ne collecte jamais de pièce d'identité** (R19). Les documents acceptés sont ceux de l'organisation : numéro BCE, statuts publiés au Moniteur belge, courrier à en-tête. On note la méthode, la date et la référence publique, sans garder de copie. Une copie reçue par messagerie est effacée après la vérification.

Un publisher est actif s'il a un compte, s'il n'est pas révoqué et si `now() < expires_at` : il accède alors au portail. Il ne publie une vraie annonce que si `trusted_at` est aussi posé. Le champ « rôle » du plan devient l'existence de cette ligne active. Un rôle par organisation (modération déléguée) attend la V2.

**`announcement`** (C1–C6, E1, E3, N5) :
- `short_id` : 10 caractères base62 tirés d'un générateur cryptographique, unique, sans lien avec l'UUID (ADR 0005).
- `organization_id` (l'organisation qui publie) ; `publisher_id`, mis à `NULL` si le publisher disparaît.
- `mosque_id` : le lieu de prière, une organisation de type `MOSQUE` (clé composite).
- `created_at` ; `prayer_date` (date locale), bornée aux 10 jours qui suivent la création par une contrainte `CHECK` (point 5) ; `prayer` (`FAJR`, `DHUHR`, `JUMUA`, `ASR`, `MAGHRIB` ou `ISHA`), avec `JUMUA` seulement un vendredi (`CHECK`) ; `estimated_time` facultatif. L'app ne calcule aucun horaire de prière (N12).
- Inhumation : `burial_kind` (`UNKNOWN`, `CEMETERY` ou `REPATRIATION`), avec `burial_cemetery_key` ou `repatriation_country` selon le cas (`CHECK`, qui accepte une ligne purgée).
- `ceremony_language` facultatif, `gender` (`MALE` ou `FEMALE`).
- `consent_name` (faux par défaut), `consent_text_version` (la version du texte de la case, point 4) et `deceased_display` (voir le point 4).
- `status` et ses horodatages : `published_at` (la publication suit la soumission sans état intermédiaire, point 5), `corrected_at`, `update_pushed_at`, `reviewed_at` (relecture a posteriori, E1), `withdrawn_at` et `withdrawn_by` (`PUBLISHER`, `TEAM` ou `RELATIVE`).
- `withdrawal_token_hash` : empreinte SHA-256 du jeton du lien de retrait remis à la famille (C6, R7).
  - Le jeton fait 128 bits aléatoires, encodés en base64url.
  - Il est créé à la publication et affiché une fois dans le portail du publisher. Le publisher peut le régénérer, ce qui annule le précédent.
  - Le jeton lui-même n'est jamais stocké ni journalisé.
- `name_expires_at`, `expires_at` et `purged_at` (voir le point 6).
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
- `region` seule, pour F4. La destination est dans le contenu chiffré (R22) ;
- `ciphertext` (64 Kio au plus) et `revision`, pour la concurrence optimiste ;
- `write_key_hash` : empreinte de la clé d'écriture (voir ci-dessous) ;
- `created_at`, et `expires_at` fixé à la création à `created_at + 30 jours`, borné par une contrainte `CHECK`.

**L'état est chiffré sur le téléphone** (AES-256-GCM). La clé ne voyage que dans le fragment du lien (`/partage/{jeton}#<clé>`), qui n'est jamais envoyé au serveur. Le serveur ne voit donc ni les prénoms, ni les étapes cochées, ni la destination (manque 5).
- **Écrire exige une clé d'écriture** dérivée de la clé du fragment (HKDF), dont le serveur ne garde que l'empreinte (R22). Le jeton du chemin ne permet que de lire le texte chiffré. Une personne qui voit l'URL sans son fragment ne peut donc pas écraser l'état.
- « Arrêter le partage » supprime la ligne avant 30 jours, avec la même clé d'écriture.
- En V1, le lien s'ouvre dans l'app seulement (décision du fondateur). Ouvert sans l'app, il mène à une page d'installation sans script, servie par `/web-public` (ADR 0005). Elle ne transmet ni le lien ni le fragment au Play Store : pas de paramètre `referrer`.
- L'état local et les clés de partage sont exclus de toute sauvegarde Android (ADR 0007).

**`checklist_usage`** (F4) : les checklists commencées et terminées, comptées **seulement avec l'accord explicite de la personne** (décision du fondateur, R17).
- L'accord est demandé dans l'app, hors du premier écran, par une case décochée au texte versionné. Il est gardé sur le téléphone seulement, et se retire dans les réglages. Sans accord, rien ne part.
- L'app compte en local. Elle envoie ses compteurs au plus une fois par jour, à une heure tirée au hasard, jamais au moment de l'événement. L'envoi ne porte ni identifiant de compte ou d'appareil, ni heure : seulement la checklist (région × destination), l'événement (`STARTED` ou `COMPLETED`) et un nombre.
- La table ne garde que des totaux par semaine : `week` (lundi de la semaine), `checklist_key`, `event` et `count`, avec une clé primaire sur les trois premiers. Il n'y a ni ligne par envoi, ni adresse IP, ni heure.
- Ce sont des agrégats anonymes, gardés 24 mois pour le tableau de bord et les dossiers de subsides. Hors de l'équipe, ils suivent la règle des petits effectifs (point 9).
- Un client modifié peut gonfler les compteurs. Ils restent indicatifs.

**`report`** (B6, C6, F3), repris de StageKamp et élargi :
- cible : exactement une parmi `organization_id`, `cemetery_key` et `announcement_id` (`num_nonnulls(...) = 1`) ;
- `type` : pour une fiche, `WRONG_INFO`, `CLOSED`, `WRONG_CONTACT` ou `OTHER` ; pour une annonce, `WITHDRAWAL_REQUEST`, `NAME_WITHOUT_CONSENT`, `FALSE_ANNOUNCEMENT` ou `WRONG_INFO`. Un signalement `NAME_WITHOUT_CONSENT` rend l'annonce anonyme tout de suite (point 4) ;
- `comment` facultatif (500 caractères au plus), statut, `reviewed_at`, `expires_at`, `purged_at`. Le commentaire n'est jamais recopié dans une notification à l'équipe ou au publisher (pré-mortem 1) ;
- anonyme, comme dans StageKamp : ni IP, ni compte. La limite de débit garde l'adresse en mémoire seulement.

**`audit_log`** (E3) : voir le point 8.

Les tables de diffusion `device` et `delivery` sont décrites dans l'ADR 0004, la table d'import `content_import` dans l'ADR 0006.

### 3. Rôles portés en base

- À chaque requête authentifiée, le backend vérifie le jeton Firebase (code de StageKamp), puis charge le compte et ses droits **depuis la base** :
  - `is_admin` pour l'équipe ;
  - les lignes `publisher` actives pour les organisations du compte, avec leur `trusted_at`.
- Les revendications personnalisées du jeton sont ignorées.
- Un droit retiré en base prend effet à la requête suivante, sans attendre l'expiration du jeton (une heure au plus).
- `is_admin` ne se pose que par une commande lancée sur le serveur, jamais par l'API.
- Un publisher n'est créé que par un admin, après la vérification manuelle de D2. Seul un admin pose `trusted_at`.

### 4. Anonymat par défaut, garanti par la base

- `deceased_display` ne contient **que le nom consenti**. `NULL` veut dire anonyme. Chaque client affiche alors la formule dans la langue du lecteur, à partir de `gender`. La formule n'est jamais stockée.
- `consent_name boolean NOT NULL DEFAULT false`, et la contrainte `CHECK (deceased_display IS NULL OR consent_name)`. Sans la case cochée, aucun code ne peut écrire un nom. C'est vérifié le 2026-10-28 sur l'image `postgis/postgis:18-3.6`.
- Le format du nom est contraint :
  - de 2 à 80 caractères ;
  - des lettres de toute écriture, des espaces, l'apostrophe, le trait d'union et le point ;
  - **aucun chiffre**, donc aucune date de naissance.
- L'API refuse un nom sans consentement (erreur RFC 9457) au lieu de l'effacer en silence.
- **La case est un texte versionné qui dit la portée du consentement** (R18). Texte FR provisoire, à relire en L-01 : « La famille accepte que le nom soit affiché dans l'app Janaza et sur la page web de l'annonce, ouverte à toute personne qui a le lien, jusqu'au lendemain de la prière. Il n'apparaît ni dans les notifications ni dans les emails. J'ai obtenu cet accord d'un proche. »
  - La version du texte est enregistrée sur l'annonce (`consent_text_version`). L'auteur et l'heure sont dans `audit_log`.
  - Le formulaire présente la case décochée.
- **Le champ du nom** est libellé « Prénom et nom, rien d'autre ». La relecture a posteriori (E1) vérifie qu'il ne contient ni cause de décès, ni âge, ni nom d'un proche. Il désactive l'apprentissage du clavier : `IME_FLAG_NO_PERSONALIZED_LEARNING` sur Android, `autocomplete="off"` dans le portail.
- **Un nom ne peut être ajouté qu'avant la publication** (R18, décision du fondateur). Un déclencheur `BEFORE UPDATE` refuse :
  - qu'un nom apparaisse sur une annonce publiée qui n'en avait pas, ou plus ;
  - que `consent_name` passe de faux à vrai après la publication.

  Après la publication, ajouter un nom demande de retirer l'annonce et d'en publier une nouvelle. Corriger l'orthographe d'un nom consenti reste possible : la correction remet `reviewed_at` à `NULL`, pour une nouvelle relecture a posteriori. Elle n'est pas poussée, puisque les notifications ne portent jamais le nom (ADR 0004).
- **Passer du nom à l'anonymat est toujours permis**, au publisher comme à l'équipe, et prévient les téléphones (ADR 0004, point 8). Le déclencheur ci-dessus empêche le nom effacé de revenir.
- **Un signalement `NAME_WITHOUT_CONSENT` rend l'annonce anonyme immédiatement** (R2, décision du fondateur).
  - Dans la transaction qui crée le signalement, l'API met `deceased_display` à `NULL` et `consent_name` à faux. L'annonce reste publiée avec la formule, et les téléphones sont prévenus (ADR 0004, point 8).
  - Le publisher et l'équipe sont notifiés sans nom, puis vérifient comment le consentement a été obtenu (relecture a posteriori).
  - Le masquage est définitif : le nom est effacé, pas caché. Un signalement abusif ne fait que rendre l'annonce anonyme, ce qui est l'état par défaut.
- **Le nom ne s'affiche que jusqu'au lendemain de la prière** (décision du fondateur) : voir `name_expires_at` au point 6.
- **Le nom ne sort que par trois portes** (R3) :
  - la page `/{shortId}`, et la route de l'API par identifiant court que lit Astro (ADR 0005) ;
  - les routes authentifiées d'un abonné (`/me/…`), limitées aux annonces qui lui ont été diffusées (lignes `delivery`, ADR 0004), avec une limite de débit par compte ;
  - les routes publisher et admin.

  Les routes publiques sans compte, dont `GET /announcements` par zone ou par organisation, renvoient la formule (selon `gender`), la mosquée, la date, la prière et l'heure estimée, **jamais `deceased_display` ni `short_id`**. Un test d'API le vérifie pour chaque route publique.

  **Aucune route sans compte ne renvoie l'UUID d'une annonce, ni son heure de création** : c'est l'identifiant que voit Google dans chaque push (ADR 0004, point 4). Le flux public le relierait sinon à une mosquée et à une date, et Google pourrait déduire la mosquée que suit chaque appareil (ajout du 2026-10-31, constat P1 de `docs/legal/sprint-3-specs-annonces.md`).
- Chacune de ces portes ne renvoie le nom que si `now() < name_expires_at`. Un seul composant de l'API construit les réponses qui portent une annonce, et il applique ce filtre. Aucun client ne recalcule cette échéance : l'API la transmet (`nameVisibleUntil`, ADR 0004).

### 5. Machine à états de l'annonce

```mermaid
stateDiagram-v2
  [*] --> DRAFT
  DRAFT --> PUBLISHED : publication par un publisher confirmé (trusted_at)
  PUBLISHED --> WITHDRAWN : publisher, équipe ou proche
  DRAFT --> EXPIRED : expires_at atteint
  PUBLISHED --> EXPIRED : expires_at atteint
```

- En français : brouillon, publié, retiré, expiré. `WITHDRAWN` et `EXPIRED` sont terminaux. L'état « en relecture » de la version initiale disparaît (voir ci-dessous).
- **Première annonce (E1), décision du fondateur.**
  - Pendant la vérification (appel ou visite), le nouveau publisher remplit le vrai formulaire en **mode essai**, avec l'équipe et un nom manifestement fictif.
  - Le mode essai passe par toutes les validations de l'API et renvoie l'aperçu de la page et de la notification. Il **n'écrit aucune annonce** : il pose seulement `publisher.test_announcement_at`. Une annonce d'essai ne peut donc ni être diffusée, ni apparaître dans un flux.
  - L'équipe relit l'essai avec le publisher, puis pose `trusted_at`.
  - Ses vraies annonces sont ensuite publiées tout de suite. Un publisher sans `trusted_at` ne peut ni enregistrer ni publier une vraie annonce (erreur RFC 9457).
  - **Relecture a posteriori** : chaque annonce publiée entre dans la file de l'équipe (F3) jusqu'à ce qu'un admin pose `reviewed_at`. L'équipe peut la corriger, la rendre anonyme ou la retirer (`withdrawn_by = TEAM`).
- **Corrections** : l'heure estimée, la prière, le lieu de prière ou d'inhumation et l'orthographe du nom (point 4) gardent le statut `PUBLISHED` et posent `corrected_at`.
- **Report de la date** (décision du fondateur) : le publisher peut décaler la date de prière **vers plus tard**, tant que le jour de la prière actuelle n'est pas terminé (à Bruxelles).
  - La date reste dans les 10 jours qui suivent la création de l'annonce. La contrainte `CHECK (prayer_date BETWEEN created_on AND created_on + 10)`, où `created_on` est `(created_at AT TIME ZONE 'Europe/Brussels')::date`, l'impose. Elle reprend la règle de la création (« date dans les 10 prochains jours ») et ne dépend pas de l'heure courante, donc elle ne gêne pas la restauration d'une sauvegarde. C'est vérifié le 2026-10-28 sur l'image `postgis/postgis:18-3.6`.
  - Des reports successifs ne peuvent donc pas prolonger une annonce : **une annonce ne vit jamais plus de 17 jours après sa création**.
  - `name_expires_at` et `expires_at` sont recalculés par la base, puisque ce sont des colonnes générées (point 6). Aucun code ne les écrit.
  - Les abonnés reçoivent un seul push « mise à jour » pour ce report (ADR 0004, point 8).
  - Avancer la date, ou la reporter au-delà de ces 10 jours, demande un retrait puis une nouvelle annonce.
- Les transitions passent par un seul service, couvert à 100 %. La base garantit la cohérence entre le statut et les horodatages (`CHECK`).
- **Une annonce est publique si `status = 'PUBLISHED'` et `now() < expires_at`.** Toute lecture (API, page publique, flux) applique ce filtre et ne dépend pas du passage du job.
- La règle « date dans les 10 prochains jours » est vérifiée par l'API, avec un message clair, et garantie par la contrainte ci-dessus. Aucune contrainte ne dépend de `now()` : elle ferait échouer la restauration d'une sauvegarde.

### 6. Fin d'affichage du nom, expiration et purge

- Deux échéances, toutes deux des **colonnes générées** à partir de `prayer_date` :
  - `name_expires_at` : `((prayer_date + 2)::timestamp AT TIME ZONE 'Europe/Brussels')`, c'est-à-dire minuit à Bruxelles à la fin du lendemain de la prière. Après, le nom n'est plus renvoyé par aucune route (point 4) ;
  - `expires_at` : `((prayer_date + 7)::timestamp AT TIME ZONE 'Europe/Brussels')`, c'est-à-dire minuit à Bruxelles au début du 7e jour après la date de prière (C5).
  - PostgreSQL refuse toute écriture dans une colonne générée, et les recalcule quand la date est reportée (point 5).
  - Les changements d'heure sont gérés par la base. C'est vérifié pour `expires_at` avec les prières du 2027-03-27 et du 2027-10-24, et pour `name_expires_at` avec une prière du 2027-03-26 (fin du lendemain la nuit du changement d'heure).
  - Toute lecture filtre sur ces deux colonnes. Une annonce ne survit donc jamais plus de 7 jours après sa prière, et son nom n'est jamais lu après le lendemain, même avec un passage horaire en retard.
- **Le job horaire** reprend le patron du passage périodique de StageKamp (ADR 0007 de StageKamp) : `@Scheduled`, verrou `pg_try_advisory_xact_lock`, horloge injectée, un passage au démarrage. Il traite deux échéances :
  - **au lendemain de la prière** : pour chaque annonce dont `name_expires_at` est atteint et qui porte encore un nom, il met `deceased_display` à `NULL`. `consent_name` reste vrai, comme trace de l'accord. Aucun message n'est envoyé aux téléphones : l'app applique la même échéance (ADR 0004, point 11) ;
  - **à l'expiration** : pour chaque annonce dont `expires_at` est atteint et `purged_at` est vide, il :
    - passe le statut `DRAFT` ou `PUBLISHED` à `EXPIRED` ;
    - met à `NULL` `deceased_display`, `gender`, `withdrawal_token_hash`, `burial_cemetery_key`, `repatriation_country`, `ceremony_language` et `estimated_time` (R21), et pose `purged_at` ;
    - supprime les lignes `delivery` de l'annonce, après avoir gardé les compteurs agrégés (ADR 0004).
- **Au retrait** (`WITHDRAWN`), la même purge a lieu tout de suite : un nom n'a plus d'usage dans une annonce retirée. Les lignes `delivery` sont supprimées dès que le signal de retrait est parti vers les téléphones (ADR 0004, point 8).
- Une contrainte `CHECK` interdit dans une ligne purgée tout nom, genre, jeton, lieu d'inhumation détaillé, pays de rapatriement, langue de cérémonie et heure estimée.
- **Journal privé du publisher** : la ligne purgée reste visible par les publishers de l'organisation pendant **12 mois après la date de prière**. Elle garde la date, la prière, la mosquée, le type d'inhumation, le statut et les horodatages, sans nom ni détail qui permettrait de reconnaître le défunt (R21). Le job supprime ensuite la ligne.
- Le même job gère aussi les autres échéances, résumées au point 7.

### 7. Rétention par donnée

| Donnée | Table | Durée | Mécanisme |
| --- | --- | --- | --- |
| Nom consenti | `announcement` | jusqu'à `name_expires_at` (fin du lendemain de la prière), ou jusqu'au masquage ou au retrait s'ils viennent avant | mise à `NULL` |
| Genre, jeton de retrait, lieu d'inhumation détaillé, pays de rapatriement, langue, heure estimée | `announcement` | jusqu'à `expires_at`, ou jusqu'au retrait s'il vient avant | mise à `NULL`, `purged_at` |
| Annonce sans nom (journal privé, C5) | `announcement` | 12 mois après la date de prière | suppression |
| Destinataires et accusés | `delivery` (ADR 0004) | jusqu'à `expires_at` de l'annonce, ou jusqu'au retrait | suppression ; compteurs gardés sur l'annonce |
| Partage de checklist chiffré | `checklist_share` | 30 jours après la création, ou jusqu'à « Arrêter le partage » | suppression de la ligne. Pas de `purged_at` : rien ne reste, et le contenu est illisible pour le serveur |
| Compteurs d'usage des checklists | `checklist_usage` | 24 mois | suppression ; agrégats anonymes |
| Commentaire de signalement | `report` | jusqu'à `expires_at` de l'annonce visée ; 90 jours pour une fiche | mise à `NULL`, `purged_at` ; ligne supprimée après 12 mois |
| Personne de référence d'un publisher | `publisher` | jusqu'à la révocation, la suppression du compte (dans la même transaction, M2-31), l'échéance de vérification non renouvelée, ou 30 jours après l'échéance d'une invitation jamais utilisée | mise à `NULL`, `purged_at` ; la ligne pseudonyme est supprimée 12 mois après la purge (ajout du 2026-10-31, P3) |
| Journal d'audit | `audit_log` | 12 mois | suppression |
| Compte, abonnements, appareils | `account`, `subscription`, `device` | jusqu'à la suppression en 1 tap (N9), ou après **12 mois d'inactivité** (décision du fondateur, R15) | suppression en cascade, puis suppression de l'utilisateur chez Google (ADR 0007) |
| Email d'un compte | `account` | tant que le compte est publisher ou admin, ou a le repli activé ou un abonnement en canal email (R10) | mise à `NULL` |
| Appareil non vu | `device` | 270 jours, comme dans StageKamp | suppression |
| Événements à rejouer après une restauration (UUID internes seulement) | fichier hors de la base (pré-mortem 2) | 35 jours | rotation |
| Toutes les données ci-dessus | sauvegardes | 30 jours au plus après leur effacement en base | rotation ; rejeu des suppressions après une restauration (pré-mortem 2) |

**Activité d'un compte** (R15) : une requête authentifiée, qui met à jour `last_active_on` (l'accusé de réception d'un push en est une), ou un clic sur le lien « Garder mon compte » d'un email d'avertissement.
- 30 jours avant les 12 mois, le job pose `inactivity_warned_at` et avertit le compte :
  - **s'il a un appareil**, par un message data silencieux. L'app répond par un appel authentifié, qui compte comme une activité, **sans rien afficher** (N1). Une app encore installée garde donc le compte en vie, puisque la personne reçoit toujours ses annonces ;
  - **sinon, s'il a un email**, par un email avec le lien « Garder mon compte » (lien signé, sans connexion) et le lien de désinscription (ADR 0004) ;
  - sinon, rien : le compte ne peut plus être joint.
- Toute activité remet `inactivity_warned_at` à `NULL`.
- Sans activité à l'échéance, le job supprime le compte, ses abonnements, ses appareils, puis l'utilisateur Firebase (ADR 0007).

**Exception à la règle `expires_at` et `purged_at` de `CLAUDE.md`** (R23) :
- `account` n'a pas ces colonnes. Son échéance se calcule à partir de `last_active_on` et des 12 mois d'inactivité, et la ligne est supprimée, pas purgée. Son email contient souvent un prénom et un nom (`prenom.nom@…`), d'où la règle de minimisation ci-dessus.
- Les contacts d'une fiche `organization` sont des contacts professionnels, publiés avec l'accord de l'organisation, parfois le portable d'un imam. Ils sont corrigés ou retirés sur demande, et revérifiés tous les 90 jours (E2).

### 8. Journal d'audit

- **Colonnes** :
  - `occurred_at` ;
  - `actor_kind` : `ACCOUNT`, `PUBLISHER`, `RELATIVE_LINK`, `PUBLIC_REPORT` ou `SYSTEM` ;
  - `actor_id` : UUID sans clé étrangère. Pour un publisher, c'est l'identifiant de la ligne `publisher`, qui survit pseudonyme à la suppression du compte ;
  - `action` : création, publication, annonce d'essai, confirmation d'un publisher (`trusted_at`), correction, report de date, relecture a posteriori, anonymisation (par le publisher, l'équipe, un signalement ou au lendemain de la prière), retrait, expiration, purge, vérification ou révocation d'un publisher, modification d'une fiche ;
  - `target_kind` et `target_id` ;
  - `changed_fields text[]` : les **noms** des champs modifiés, jamais leurs valeurs.
- **Ce qu'il ne contient jamais** : un nom, un email, un jeton, un commentaire ou une adresse IP.
- **Ajout seul** : un déclencheur refuse tout `UPDATE`, et tout `DELETE` d'une ligne de moins de 12 mois.

### 9. Abonnements et article 9 du RGPD

**Suivre une mosquée**, et même avoir un compte dans une app de janaza, rend une conviction religieuse probable : c'est une donnée sensible (article 9). Conséquences :
- **Base légale** : le consentement explicite (article 9.2.a), que N8 prévoit déjà pour les abonnements.
  - Il est demandé à la création du compte, par une case distincte et décochée qui nomme cette inférence.
  - Le texte dit aussi que le repli par email est activé par défaut, et comment le couper (R10).
  - Le texte est versionné (`consent_version`, `consented_at`).
  - Le retirer revient à supprimer ses abonnements ou son compte, en un tap.
- **Les abonnements ne sortent jamais du backend** :
  - ni vers Google : pas de topics FCM (ADR 0004 et 0007) ;
  - ni vers les logs, Sentry, les publishers ou un export ;
  - Brevo ne reçoit que l'email du destinataire et un texte sans nom de défunt ni de mosquée (ADR 0004).
- **L'admin ne voit que des agrégats** : le nombre d'abonnés par zone et par mosquée (F4), jamais la liste de qui suit quoi.
- **Petits effectifs** (R24) : tout agrégat montré hors de l'équipe (publishers, partenaires, dossiers de subsides), abonnés ou compteurs de checklists, est arrondi et masqué sous 10.
- **Les destinataires d'une annonce** (`delivery`) disent qui suit quelle zone ou quelle mosquée : ils sont supprimés à l'expiration ou au retrait de l'annonce.
- La DPIA (L-01) traite ces données comme sensibles.

Le RGPD ne protège pas les personnes décédées (considérant 27). N5 s'applique quand même, par choix de produit, et un nom de défunt peut révéler des données sur ses proches vivants.

## Alternatives considérées

- **Stocker la formule anonyme dans `deceased_display`** (lecture littérale du plan) : figée dans une langue, et la base ne pourrait plus distinguer un nom d'une formule dans sa contrainte de consentement.
- **Une table `deceased` séparée, supprimée à la purge** : une suppression au lieu d'une mise à `NULL`. En contrepartie, une jointure sur chaque lecture, et la contrainte de consentement devient un déclencheur.
- **Chiffrer le nom avec une clé par annonce, détruite à la purge** (effacement cryptographique) : le nom disparaîtrait aussi des sauvegardes. Mais il faut gérer des clés hors de la base. À reconsidérer si la rétention des sauvegardes dépasse 30 jours.
- **Expiration seulement par filtre de lecture, sans purge** : le nom resterait en base indéfiniment, contre C5 et N5.
- **`expires_at` calculé par l'application** : un code fautif ou une mise à jour SQL pourrait le changer. La colonne générée le rend impossible à modifier, même quand la date est reportée.
- **Date de prière figée après la soumission** (version initiale de cet ADR) : un report de la prière obligeait à retirer l'annonce et à en publier une nouvelle, avec deux notifications. Remplacée par le report borné (décision du fondateur).
- **Une colonne `name_purged_at`** pour la fin d'affichage du nom : `name_expires_at` et `deceased_display IS NULL` suffisent à savoir si le nom a été effacé.
- **Garder l'état `IN_REVIEW` pour la première vraie annonce** (lecture littérale de E1, version initiale) : une première annonce publiée la nuit attendait l'équipe, et la prière pouvait passer avant l'approbation. Remplacé par l'annonce d'essai (décision du fondateur).
- **Enregistrer l'annonce d'essai comme une annonce, avec un drapeau `is_test`** : l'équipe la verrait dans l'admin. Mais chaque lecture publique, le flux et la diffusion devraient exclure ce drapeau, et un seul oubli pousserait une fausse janaza à tous les abonnés. Le mode essai n'écrit rien.
- **Garder le nom masqué pour pouvoir le remettre après un signalement abusif** (proposition de la revue, R2) : il faudrait conserver une copie cachée du nom, contre la minimisation. La remettre contredirait aussi l'interdiction d'ajouter un nom après la publication (R18).
- **Aucune mesure d'usage des checklists en V1** (proposition de la revue, R17) : remplacée par des compteurs anonymes avec accord explicite (décision du fondateur).
- **Avertir un compte inactif par une notification visible** (proposition de la revue, R15) : contraire à N1. Le message silencieux suffit à savoir si l'app est encore installée.
- **Subscription avec langue et heures silencieuses, comme dans le plan** : deux abonnements d'un même compte pourraient demander deux langues pour une seule notification.
- **ChecklistShare en clair** : plus simple d'environ une demi-journée, mais les prénoms des proches et l'avancement des démarches seraient stockés sur le serveur, contre N6.
- **Abonnements gardés sur le téléphone seulement**, avec un envoi de chaque annonce à tous les appareils : aucune donnée de l'article 9 sur le serveur. Mais le repli email (N14) et le canal email (D3) exigent de savoir côté serveur qui devait recevoir l'annonce (ADR 0004).

## Conséquences

- **Avantages** :
  - L'anonymat par défaut, l'âge maximal d'une annonce, la fin d'affichage du nom et l'absence de nom après la purge sont garantis par la base, même en cas de bug de l'API.
  - Le nom n'est lisible que jusqu'au lendemain de la prière, et une annonce ne vit jamais plus de 17 jours après sa création, même avec des reports.
  - Une famille qui n'a pas le lien secret peut rendre une annonce anonyme la nuit, sans attendre l'équipe.
  - En dehors du nom, aucun champ libre de l'annonce ne peut porter une cause de décès ni une date de naissance. Le nom lui-même ne contient pas de chiffre, et il est relu (E1).
  - Une annonce d'essai ne peut pas partir chez les abonnés, puisqu'elle n'est pas enregistrée.
  - Le serveur ne détient aucune donnée nominative du parcours des 72 heures (N6), ni la destination d'un partage.
- **Inconvénients** :
  - Avancer la date de prière, ou la reporter au-delà des 10 jours qui suivent la création, oblige à retirer l'annonce et à en publier une nouvelle. Les abonnés reçoivent alors deux notifications. Le formulaire du publisher proposera « republier avec une autre date ».
  - Un publisher dont l'annonce d'essai n'a pas été faite ne peut pas publier. Sa janaza passe alors par WhatsApp, comme avant. La vérification doit donc toujours inclure l'essai.
  - Un signalement abusif peut rendre anonyme une annonce que la famille voulait nominative, et le nom ne revient pas.
  - Le chiffrement du partage et la clé d'écriture ajoutent du code au mobile (M3-06). Un proche sans l'app ne peut pas ouvrir le lien en V1. Un changement de téléphone perd la checklist en cours, puisque l'app n'est pas sauvegardée (ADR 0007).
  - Les compteurs F4 ne couvrent que les personnes qui ont donné leur accord, et un client modifié peut les gonfler. Ils restent indicatifs.
  - L'email des comptes qui ont le repli activé, c'est-à-dire la plupart puisqu'il l'est par défaut, est une donnée de plus en base, chez nous et chez Brevo (ADR 0004, 0007).
  - Le fichier d'événements à rejouer et la procédure de restauration ajoutent du travail à M2-38.
- **Écarts avec la revue privacy** (`docs/legal/revue-adr-0003-0007.md`) :
  - R2 : le nom masqué par un signalement ne peut pas être remis par l'équipe (voir les alternatives).
  - R3 : les routes d'un abonné sont limitées, en plus, aux annonces qui lui ont été diffusées.
  - R7 : le lien de retrait vaut pour une annonce `PUBLISHED` seulement, puisque l'état `IN_REVIEW` disparaît.
  - R15 : l'avertissement passe par un message silencieux, pas par une notification visible (N1).
  - R17 : des compteurs avec accord explicite, au lieu d'aucune mesure (décision du fondateur).
  - R18 : la « nouvelle annonce relue comme une première annonce » ne s'applique plus, puisqu'aucun publisher non confirmé ne peut publier (E1). Le texte de la case dit « jusqu'au lendemain de la prière » au lieu de « 7 jours ».

### Pré-mortem du 2026-10-28 (skill `the-fool`)

Hypothèse : en juin 2027, la gestion des annonces a échoué. Les causes plausibles, et ce qu'elles changent :

1. **Le nom survit hors de la base.**
   - Risque : une notification, un email, un événement d'agenda, l'aperçu WhatsApp d'un lien ou le texte de partage gardent le nom bien après J+7, chez Google, Meta ou dans une boîte mail.
   - **Règle (liste fermée, R6)** : le nom n'apparaît qu'à quatre endroits, et seulement jusqu'au lendemain de la prière :
     - l'écran d'annonce de l'app ;
     - le corps de la page `/{shortId}` ;
     - le portail du publisher et l'admin ;
     - les réponses d'API qui servent ces trois écrans (point 4).

     Il n'apparaît jamais ailleurs :
     - notifications push, y compris sur l'écran verrouillé ;
     - emails de toute sorte (repli, canal email, équipe, publisher, retrait, inactivité) ;
     - événements d'agenda (`.ics` du web et agenda Android de l'app) ;
     - `<title>`, `<meta name="description">`, balises Open Graph et Twitter, images d'aperçu, données structurées ;
     - texte de partage, URL ;
     - journaux, Sentry, journal d'audit.

     Une notification interne (équipe, publisher) contient un lien vers le portail ou l'admin, la mosquée et la date. Jamais le nom, ni le commentaire d'un signalement.
   - **Test canari** (M2-23, puis à chaque nouveau canal) :
     - un scénario e2e publie une annonce au nom fictif unique (par exemple « Zorbec Canarius »), corrige son orthographe, la reporte, la laisse passer le lendemain de la prière, puis en masque une autre par un signalement, en retire une troisième et en laisse une quatrième expirer ;
     - il cherche ensuite ce nom dans tout ce qui sort : messages du faux FCM, emails du faux Brevo, `.ics`, en-têtes et `<head>` de la page, flux public, journaux de tous les conteneurs, événements du faux Sentry, `audit_log` ;
     - il vérifie aussi que le nom n'est plus renvoyé après `name_expires_at` ;
     - le test échoue si le nom figure là où il ne doit pas.
2. **Une restauration ressuscite des données supprimées** (R8).
   - Risque : une sauvegarde de la veille, restaurée, annule un retrait ou un masquage demandé par une famille (C6), remet des noms purgés, ressuscite des comptes supprimés et des abonnements retirés, puis relance des envois.
   - **Procédure de restauration** (M2-38), dans cet ordre, avant de rouvrir le trafic :
     1. démarrer le backend avec `ANNOUNCEMENT_BROADCAST_ENABLED=false`, sans le repli email et sans les suppressions pour inactivité, pour que rien ne parte ;
     2. lancer la purge ;
     3. rejouer les événements survenus depuis l'heure de la sauvegarde : suppressions de comptes, suppressions d'abonnements, désinscriptions email, retraits d'annonces, passages à l'anonymat, révocations de publishers et arrêts de partage ;
     4. marquer comme terminées les diffusions des annonces publiées avant la restauration ;
     5. rouvrir le trafic, puis réactiver la diffusion et le repli. Les suppressions pour inactivité ne reprennent que 30 jours plus tard, puisque les activités postérieures à la sauvegarde sont perdues.

     Pour l'étape 3, le backend écrit ces événements (`account.deleted`, `subscription.deleted`, `account.email_unsubscribed`, `announcement.withdrawn`, `announcement.anonymised`, `publisher.revoked`, `checklist_share.deleted`) dans un fichier à part, une ligne JSON par événement, avec les seuls UUID internes. Ce fichier est sur un volume distinct de celui de la base, copié au moins toutes les heures dans le stockage des sauvegardes, et gardé 35 jours.
   - **Sauvegardes** : quotidiennes, logiques (`pg_dump`), chiffrées, stockées dans l'UE, en rotation sur **30 jours au plus** (décision du fondateur).
     - Un nom vit donc au plus jusqu'au lendemain de la prière en base, puis 30 jours dans les sauvegardes. La politique de confidentialité le dit.
     - Une sauvegarde logique ne contient ni les anciennes versions des lignes qui restent dans les fichiers de la base, ni de journal WAL archivé.
     - Si cette durée devait dépasser 30 jours, l'effacement cryptographique (voir les alternatives) deviendrait obligatoire.
   - **Test trimestriel de restauration** (N16, R16) : sur le VPS, dans un conteneur isolé sans réseau sortant, détruit après le test. Il vérifie des nombres (lignes par table, dernière annonce, purge relancée), jamais le contenu. Une sauvegarde réelle n'est jamais copiée sur un poste de développement, ni lue par un outil d'IA.
   - **Exploitation** (R16) :
     - l'admin retrouve une annonce par son identifiant court, sa mosquée et sa date, jamais par le nom ;
     - sur le serveur, `psql` tourne sans historique (`PSQL_HISTORY=/dev/null`) ;
     - les demandes des familles reçues par email ou par téléphone sont effacées de la messagerie une fois traitées.
3. **Le job horaire s'arrête sans bruit.**
   - Risque : une exception fait annuler chaque passage, et les noms restent en base.
   - Les lectures restent sûres, car elles filtrent sur `name_expires_at` et `expires_at`.
   - Une sonde d'exploitation (M2-38) alerte si une annonce a dépassé `expires_at` depuis plus de 2 heures sans `purged_at`, ou `name_expires_at` depuis plus de 2 heures avec un nom.
   - Le job traite les annonces par lots, pour qu'une ligne en échec ne bloque pas les autres.
4. **Le flux public est aspiré.**
   - Risque : quelqu'un archive chaque jour les annonces nominatives, et l'effacement ne sert plus à rien.
   - Le flux public sans compte ne contient ni nom ni identifiant court (point 4). Limites de débit (`TokenBucket` de StageKamp), aucun historique interrogeable, aucun export.
   - Un abonné peut toujours copier ce qu'il reçoit : c'est un risque résiduel, décrit dans la DPIA.
5. **Une fuite de la base** révélerait une liste d'emails et de mosquées suivies, donc une liste de musulmans de Bruxelles.
   - Parades : minimisation (ni position, ni historique des destinataires, email seulement quand il sert), suppression des comptes après 12 mois d'inactivité, sauvegardes chiffrées, base non exposée sur le réseau.
   - L'impact reste élevé : c'est le premier risque à décrire dans la DPIA.

Pré-mortem de la révision (même date, mêmes hypothèses), sur les mécanismes ajoutés :

6. **Des reports successifs font vivre une annonce indéfiniment.**
   - Risque : un publisher reporte la date de 10 jours, puis encore de 10 jours, et le nom reste en ligne des semaines.
   - Parade : la contrainte sur `created_at` (point 5), qui borne toute date à 10 jours après la création, et le report seulement avant la fin du jour de la prière actuelle. Des tests couvrent les bornes, de part et d'autre de minuit à Bruxelles.
7. **Chaque client calcule la fin d'affichage du nom à sa façon.**
   - Risque : Astro, ou l'app avec le fuseau du téléphone, affiche encore le nom le surlendemain.
   - Parade : seule la base calcule `name_expires_at`. L'API ne renvoie le nom qu'avant cette heure, et transmet l'échéance à l'app, qui ne la recalcule pas. Astro affiche ce que l'API renvoie. Des tests avec l'horloge pilotée couvrent la nuit du changement d'heure.
8. **L'annonce d'essai part chez les abonnés.**
   - Risque : une annonce « Fictif Essai » est poussée à 3 000 abonnés, et la confiance des mosquées est perdue en un soir.
   - Parade : le mode essai n'écrit aucune annonce (point 5). Il n'existe pas de drapeau à oublier dans un filtre.
9. **Le masquage par signalement est détourné.**
   - Risque : un script signale toutes les annonces nominatives comme publiées sans accord.
   - Parades : le bouton n'existe que sur la page d'une annonce, qu'il faut avoir reçue par lien ; la limite de débit des signalements ; l'équipe voit le pic dans sa file. Au pire, les annonces deviennent anonymes, ce qui est l'état par défaut.

## Amendement du 2026-10-29 (specs M2-09 à M2-14)

Les specs du sprint 2 (`docs/specs/M2-09-M2-10-referentiels.md`, `M2-12-import-et-checklists.md`, `M2-14-signalements.md`) précisent le point 2. Les inventaires M0 (`docs/sources/`) ont montré que plusieurs conditions ne sont pas publiées, et qu'Anderlecht propose une concession « 3 corps », et non trois concessions.

- **`cemetery`** :
  - les conditions deviennent `residents` (`RESIDENTS_ONLY`, `OPEN`, `UNKNOWN`) avec `resident_communes`, les communes dont les habitants sont acceptés à coup sûr ; `concession` (`REQUIRED`, `NOT_REQUIRED`, `UNKNOWN`) avec `concession_bodies`, le nombre de corps de la concession proposée, au lieu d'un « nombre de concessions obligatoires », et `concession_years` ; `shroud` (`ALLOWED`, `NOT_ALLOWED`, `UNKNOWN`) ; `orientation` (`QIBLA`, `OTHER`, `UNKNOWN`), qui rapporte la déclaration du gestionnaire (N12). Des mots plutôt que `YES` et `NO`, qu'un analyseur YAML 1.1 lit comme des booléens ;
  - `status` (`EXISTING`, `PLANNED`) : les parcelles prévues par l'appel à projets régional sont décrites, mais l'API ne les renvoie que sur demande ;
  - l'adresse est facultative (l'accès au cimetière de l'intercommunale n'est pas publié) ; la position est obligatoire pour un cimetière `EXISTING` ;
  - le gestionnaire est `manager_key`, la clé d'une organisation de contenu de type `COMMUNE` ou `INTERCOMMUNALE` ; la région est celle de la commune, sans colonne propre ;
  - `revision`, `imported_at` et `withdrawn_at` viennent de l'import (ADR 0006).
- **`organization`** : `name_nl` (nom officiel, non traduit) ; `phones jsonb`, chaque numéro avec son libellé et ses horaires ; `on_call` ; `service_regions`, les « zones couvertes » d'une pompe funèbre (B3), à la maille de la région ; `country` pour un consulat ; `details` et `sources` pour les fiches de contenu ; `UNIQUE (id, type)`, cible des clés composites de `publisher` et d'`announcement` ; au plus une fiche `COMMUNE` active par commune, cible des boutons « appeler la commune » (A5). La clé étrangère de `verified_by` vers `account` arrive avec M2-15.
- **`commune`** : le contour `boundary` n'arrive qu'avec son premier usage, les abonnements par zone (M2-31), dans sa propre migration avec la source, la licence et la date du jeu de données. La recherche de l'annuaire par commune (M2-13) n'en a pas besoin.
- **`checklist`** : `content jsonb` garde le fichier validé entier, y compris les relecteurs (une entrée par séance de relecture) et le `reviewed_by` de chaque étape (ADR 0006, amendement du même jour). Pas de colonnes séparées pour les relecteurs.
- **`report`** : la colonne `announcement_id` existe dès M2-14, sans clé étrangère ; M2-16 l'ajoute avec la table `announcement`. Pour une fiche, `expires_at = created_at + 90 jours`, écrit par l'API avec l'horloge injectée ; pour une annonce, l'échéance de l'annonce (M2-16).
- **Erreurs inattendues** (point 1) : le 500 sans détail et `logServerErrorDetail=false` arrivent avec M2-14, première table où entre un texte libre.

## Amendement du 2026-10-29 : signalements (relecture privacy de M2-14, `docs/legal/m2-14-signalements.md`)

Décisions du fondateur du 2026-10-29 (section 14 du plan) et constat S1 de la relecture :
- Un signalement `NAME_WITHOUT_CONSENT` n'accepte aucun commentaire : `CHECK (type <> 'NAME_WITHOUT_CONSENT' OR comment IS NULL)`, et refus côté API.
- Le commentaire d'un signalement visant une annonce est purgé dans la même transaction que le retrait, l'anonymisation ou la purge de l'annonce, et à la décision de l'équipe. Le commentaire est effacé au premier de ces événements : décision de l'équipe, retrait, passage à l'anonymat, fin du nom, expiration. Un commentaire écrit après la fin du nom vit jusqu'à la décision ou l'expiration (phrase corrigée le 2026-10-31, constat P12). Le test « canari » du point 6 couvre ce chemin (M2-16 à M2-20).
- Un signalement d'annonce désigne l'annonce par l'identifiant de son lien court, jamais par son UUID. Le serveur résout l'UUID ; la colonne `report.announcement_id` reste un UUID, avec sa clé étrangère validée en M2-16. Toute réponse à un identifiant inconnu, expiré, retiré ou non publié est la même.
- Signalements sur une fiche : supprimés 30 jours après la décision de l'équipe (avec le back-office, M2-28), et au plus tard 90 jours après leur création (déjà en place).
- La famille qui veut être rappelée voit le contact de l'équipe ; aucun champ de coordonnées n'est ajouté.

## Amendement du 2026-10-31 (specs du sprint 3, M2-15 à M2-23)

Les specs `docs/specs/M2-15-comptes-et-roles.md`, `M2-16-M2-17-annonce-et-publication.md`, `M2-18-M2-19-corrections-et-retraits.md`, `M2-20-expiration-et-purge.md`, `M2-21-lecture-et-moderation.md`, `M2-23-recette-annonces.md` et `sprint-3-schema-et-export.md` précisent les points 2 à 8. Les migrations ont été vérifiées le 2026-10-31 sur `postgis/postgis:18-3.6`.

Elles intègrent la revue privacy du même jour (`docs/legal/sprint-3-specs-annonces.md`, P1 à P14) et les décisions par défaut du lead sur ses questions, que le fondateur peut changer. Le point 4 (UUID, P1) et le tableau du point 7 (personne de référence, P3) ont été modifiés en conséquence, ainsi que la phrase de l'amendement précédent sur les commentaires (P12).

- **`account`** (point 2) : chaque colonne arrive avec son premier usage.
  - M2-15 : `firebase_uid`, `language`, `is_admin`, `last_active_on`.
  - M2-33 : `email`.
  - M2-31 : heures silencieuses, `email_fallback`, consentement et `inactivity_warned_at`.

  Aucun email n'est stocké avant de servir.
- **Consentement de l'article 9** (point 9) : il n'est pas demandé pour un compte publisher ou admin, compte professionnel créé sur la base de l'accord de publication. La DPIA traite l'inférence. Pour un abonné, l'app le demande avant la connexion (ADR 0007, point 6). Le serveur l'exige avant tout abonnement et tout appareil (M2-31, M2-32).
  - **Décision par défaut du lead** : le portail reste sans case de consentement de l'article 9 jusqu'à l'avis de l'avocat sur la base juridique (article 9.2.e ou information suffisante). Les comptes de tous les environnements restent fictifs d'ici là.
  - **Conditions de la revue privacy** :
    - une notice d'information dans le portail, avant la saisie du code d'invitation (M2-24, L-01) ;
    - M2-31 enregistre le consentement dans la requête qui crée un compte d'abonné, ou supprime après 24 heures un compte sans rôle ni consentement ;
    - jamais de revendication personnalisée chez Google.
- **Rattachement d'un compte à un `publisher`** (points 2 et 3) : par un code d'invitation à usage unique, lu à la personne pendant l'appel de vérification.
  - 12 caractères de Crockford, soit 60 bits, valable 72 heures.
  - Seule son empreinte est stockée (`invitation_code_hash`, `invitation_expires_at`), avec une limite de débit par compte, tenue en mémoire dans une table bornée.
  - L'équipe n'a besoin d'aucune donnée que le compte ne stocke pas. Une personne par ligne, une ligne par organisation et par personne, rattachée une seule fois.
  - `trusted_at` ne se pose qu'après une annonce d'essai faite par le compte rattaché, postérieure à la ligne `PUBLISHER_LINKED` d'`audit_log`.
  - La référence de vérification n'est plus un texte libre : `verification_kind` (`BCE` ou `MONITEUR`) et `verification_number` (10 chiffres). Aucun nom ni numéro de registre national ne peut y entrer (P3).
  - La ligne pseudonyme est supprimée 12 mois après sa purge (P3).
- **`audit_log`** (point 8) est créé avec M2-15, dont les actions sur les publishers sont auditées. La suppression du job est bornée aussi par l'horloge de la base, comme le déclencheur.
  - `action` est une liste fermée (`CHECK (action IN (…))`), étendue par la migration de chaque tâche qui en ajoute (P8).
  - `changed_fields` ne prend que des colonnes réelles de la table visée, tirées d'une liste par cible dans le code ; le motif de la base reste le filet.
- **`announcement`** (points 4 et 5) :
  - le déclencheur refuse aussi : la modification de `id`, `short_id`, `created_at` et `organization_id` (la borne des 10 jours en dépend) ; la sortie d'un état terminal ; l'effacement de `purged_at` ; une date de prière avancée ;
  - une annonce retirée ou expirée est toujours purgée (`announcement_purged_when_ended`) ;
  - après la publication, la preuve du consentement est immuable : `consent_text_version` et `published_at` ne changent plus, et `publisher_id` ne peut que passer à `NULL` (P7) ;
  - le format du nom refuse explicitement les chiffres d'autres écritures, que la classe `[[:alpha:]]` de glibc compte comme des lettres ;
  - la migration refuse une base dont la locale ne classe pas les lettres arabes et turques comme des lettres.
- **Garde des noms fictifs hors production** : la contrainte `announcement_fictitious_name_nonprod` est posée par un callback Flyway (`db/nonprod/afterMigrate.sql`) sauf en production. `JANAZA_ENVIRONMENT` est obligatoire (P4) :
  - `production` et `staging` sont liés chacun à un projet Firebase exact, et le projet de production est refusé ailleurs ;
  - `local`, `test` et `e2e` exigent une adresse publique `localhost`, `staging` et `production` une adresse `https`. L'horloge pilotée de l'e2e ne peut donc pas exister sur un hôte déployé ;
  - le déploiement vérifie la contrainte dans les deux sens (absente en production, présente en staging), et une procédure dit comment la retirer d'une base de production (M2-37).
- **Corrections** (point 5) : le **genre** est aussi corrigeable. Un genre faux affiche la mauvaise formule, et ce n'est pas un nom.
- **Commentaires de signalement** (point 7, amendement du 2026-10-29) :
  - effacés aussi à la fin d'affichage du nom (lecture stricte de « passage à l'anonymat ») ;
  - un commentaire écrit après la fin du nom, le masquage ou l'anonymisation vit jusqu'à la décision de l'équipe ou l'expiration, 7 jours au plus ; l'équipe décide les signalements d'annonce en premier (M2-28, P12) ;
  - signalement d'une fiche : le commentaire est effacé 30 jours après la décision ou 90 jours après l'envoi, et la ligne pseudonyme est supprimée après 12 mois, comme dans StageKamp.
- **Notifications internes** : nouvelle table `internal_notification`, qui ne contient que des identifiants (audience, organisation, sorte, annonce, signalement). C'est la boîte où M2-28 (admin), M2-26 (portail) et M2-33 (emails) lisent les retraits par un proche, les masquages et les signalements d'annonce. Ni nom ni commentaire ; supprimée après 90 jours.
- **Portes du nom** (point 4) :
  - la route par identifiant court que lit Astro est **interne** (`/api/v1/internal/…`, jeton partagé `JANAZA_INTERNAL_TOKEN`, refusée au reverse proxy), comme les routes du lien de retrait ; le filtre du jeton est dans la chaîne de sécurité et reconnaît les routes internes par la même constante que la règle `permitAll` (P5) ;
  - le flux public ne liste que les prières du jour et à venir, sur chaque page quel que soit le curseur ;
  - il ne renvoie **aucun identifiant d'annonce** (décision par défaut du lead), et son curseur est chiffré (AES-GCM, clé tirée au démarrage et gardée en mémoire) : ni l'UUID, ni l'heure de création n'en sortent (P1) ;
  - l'accusé de réception de M2-32 répond 404 sans ligne `delivery` ; la page, l'`.ics` (`UID` compris) et le texte de partage de M2-29 ne portent jamais l'UUID (P1) ;
  - la limite de débit du flux et des routes internes est celle du reverse proxy, par adresse IP, et non un seau global dans le backend (pré-mortem 4), qui laisserait un seul client bloquer tout le monde.
- **Fichier de rejeu** (pré-mortem 2) : écrit en M2-38, à partir des événements de domaine publiés dès le sprint 3. Il ne sert qu'avec des sauvegardes de données réelles.
- **`commune`** : les communes hors Région qui accueillent un cimetière géré par une commune bruxelloise (Beersel pour Forest, Wezembeek-Oppem pour Etterbeek) entrent dans la table, en `FLANDERS`. La région d'un cimetière reste celle de son lieu.
