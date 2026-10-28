# ADR 0004 — Diffusion des annonces : push FCM par appareil, accusés de réception, repli email Brevo

- **Statut** : acceptée (décision du 2026-10-28)
- **Révisé** : 2026-10-28, après la revue privacy (docs/legal/revue-adr-0003-0007.md) et les décisions du fondateur (section 14 du plan)
- **Date** : 2026-10-28
- **Exigences liées** : C3, C5, C6, D1, D3, N1, N4, N5, N8, N14, section 7 du plan (flux, étapes 4 et 5), ADR 0003, ADR 0005, ADR 0007, ADR 0008 de StageKamp

## Contexte

Une annonce publiée doit arriver chez les abonnés de la zone (commune + rayon) et chez ceux de la mosquée (C3), dans la langue de chacun. N14 exige que 95 % des annonces soient délivrées en moins de 2 minutes, avec un repli par email si le push échoue. Une correction de l'heure ou du lieu déclenche **une seule** notification « mise à jour » (flux, étape 5).

La section 8 du plan prévoyait des **topics FCM** par zone et par organisation, « sans boucle serveur ». Les décisions du 2026-10-28 (section 14 du plan) les remplacent par un envoi par appareil, pour trois raisons :
- un topic ne sait pas faire « commune + rayon » ;
- un topic ne dit pas quel abonné n'a rien reçu, ce dont le repli email a besoin ;
- un topic confie à Google le lien entre un appareil et une mosquée, donc une donnée de l'article 9 (ADR 0003).

StageKamp envoie déjà ses alertes par l'API HTTP v1 de FCM, un message de type data par appareil, avec des accusés de réception (ADR 0008 de StageKamp, M1-10). Ce code est repris (ADR 0001).

Volumes visés la première année (section 9 du plan) : 3 000 abonnés, 20 mosquées et 5 pompes funèbres, de 2 à 10 annonces par mosquée et par mois.

La revue privacy du 2026-10-28 (R1, R6, R8, R10, R20) a montré que le nom pouvait encore sortir par la notification affichée, le cache de l'app et les emails, et que le `ttl` du push révélait la date de la prière à Google. Les décisions du fondateur qui y répondent (section 14 du plan) :
- la notification ne contient **jamais** le nom ;
- l'email contient la date, la prière et le lien, **sans nom de défunt ni de mosquée**, avec un lien de désinscription ; le repli reste actif par défaut ;
- la date de prière peut être reportée, et les abonnés reçoivent alors un seul push « mise à jour » ;
- le nom ne s'affiche que jusqu'au lendemain de la prière (ADR 0003).

## Décision

1. **Diffusion désactivée par défaut.** `ANNOUNCEMENT_BROADCAST_ENABLED=false` tant que M2-23 n'a pas validé la modération et l'expiration de bout en bout (`CLAUDE.md`). Sans ce drapeau, une annonce publiée est visible dans le flux et sur sa page, mais rien n'est envoyé.
2. **Déclenchement à la publication** (passage à `PUBLISHED`). Un publisher confirmé publie sans état intermédiaire (ADR 0003, point 5).
   - Après la validation de la transaction, le service de diffusion calcule les destinataires en une requête SQL, écrit une ligne `delivery` par compte, puis envoie aussitôt.
   - Un passage de rattrapage toutes les 30 secondes reprend une diffusion interrompue, par exemple par un redémarrage. Il reprend le patron de StageKamp : verrou consultatif PostgreSQL et horloge injectée (ADR 0007 de StageKamp).
   - L'unicité de `delivery` (`announcement_id`, `account_id`) empêche tout doublon, même avec deux instances pendant un déploiement.
3. **Destinataires calculés en SQL avec PostGIS** :

   ```sql
   SELECT s.account_id
   FROM subscription s
   JOIN commune c ON c.nis_code = s.commune_nis
   WHERE s.kind = 'ZONE'
     AND ST_DWithin(c.boundary, (SELECT location FROM organization WHERE id = :mosqueId), s.radius_m)
   UNION
   SELECT s.account_id
   FROM subscription s
   WHERE s.kind = 'ORGANIZATION' AND s.organization_id IN (:mosqueId, :publishingOrganizationId)
   ```

   - La zone se mesure depuis le **lieu de prière** (la mosquée de l'annonce). Un rayon de 0 veut dire « dans la commune ».
   - **Canal d'un compte** (R10) :
     - le push, si au moins un de ses abonnements concernés est en push et qu'il a un appareil ;
     - sinon, l'email, seulement pour les abonnements en canal `EMAIL`.
   - **Le repli par email suppose un appareil.** Quand FCM déclare invalide le dernier appareil d'un compte, l'annonce en cours part encore par le repli, avec le lien de désinscription (point 6). Ensuite, un compte sans appareil ne reçoit plus d'email pour ses abonnements en push. Une personne qui a désinstallé l'app ne reçoit donc pas indéfiniment des emails qu'elle n'a pas choisis.
4. **Push par appareil, avec l'identifiant de l'annonce seulement.**
   - Le client FCM de StageKamp envoie un message par appareil : `{"message": {"token": …, "data": {"a": "<uuid de l'annonce>"}, "android": {"priority": "HIGH", "collapse_key": "<uuid de l'annonce>", "ttl": "86400s"}}}`.
   - Il n'y a ni bloc `notification`, ni `analytics_label`, ni texte, ni nom.
   - **Durée de vie fixe** : 24 heures pour tous les messages (R20). Un `ttl` calculé sur la date de prière la révélerait à Google. Un téléphone qui reçoit le message après le jour de la prière vérifie l'annonce sur l'API, et n'affiche au plus qu'une notification silencieuse (point 5).
   - **Même `collapse_key` pour l'annonce, sa mise à jour et le signal de retrait** : un téléphone hors ligne n'en reçoit qu'un, et l'app affiche de toute façon la dernière version.
   - Envoi en parallèle borné, sur des threads virtuels, comme dans StageKamp.
5. **Accusé de réception et récupération du contenu en un seul appel.**
   - À la réception du message, l'app appelle `POST /api/v1/me/deliveries/{announcementId}/receipt`, sur le modèle de `/me/notifications/{id}/receipt` dans StageKamp. Cet appel authentifié enregistre la première heure de réception et renvoie le contenu de l'annonce :
     - le nom consenti, seulement avant `name_expires_at` (ADR 0003, point 4) ;
     - `nameVisibleUntil` et `expiresAt`, que l'app utilise pour son cache (point 11).
   - **La notification ne contient jamais le nom** (R1, décision du fondateur), même si l'annonce en porte un. L'app la construit dans la langue du compte : « Prière de janaza — <mosquée>, après <prière> », avec la date. Le texte exact est fixé avec l'ux-designer (M3-10).
     - Le nom ne s'affiche qu'à l'ouverture de l'annonce dans l'app.
     - Ni l'écran verrouillé, ni une montre connectée, ni une app qui lit les notifications ne reçoit donc le nom.
   - **Sur l'écran verrouillé**, la version publique dit seulement « Prière de janaza », sans la mosquée suivie (`VISIBILITY_PRIVATE` avec une version publique).
   - La notification disparaît d'elle-même à la fin du jour de la prière (`setTimeoutAfter`). Une mise à jour la remplace avec la nouvelle échéance.
   - **L'app affiche toujours une notification** pour chaque message de priorité haute, éventuellement silencieuse : c'est le cas d'une janaza dont le jour est passé. Sinon, Android et FCM déclassent la priorité des messages de l'app.
6. **Emails par Brevo** (UE), par l'API transactionnelle v3, appelée avec le `RestClient` de Spring, sans SDK.
   - **Quand** : un passage toutes les 30 secondes envoie l'email de repli si :
     - le push est parti depuis au moins 2 minutes ;
     - aucun appareil du compte n'a accusé réception ;
     - aucun email n'est déjà parti ;
     - le jour de la prière n'est pas terminé ;
     - le compte a un email, a le repli activé, et avait un appareil au moment de l'envoi (point 3).

     Les abonnements en canal email reçoivent l'email tout de suite, sans attendre.
   - **Contenu (repli et canal email)** (R6, R10, décision du fondateur) :
     - objet générique : « Nouvelle annonce de janaza » ;
     - corps : la date, la prière, l'heure estimée et le lien court de la page, dans la langue du compte ;
     - **jamais le nom du défunt, ni le nom de la mosquée** : un email reste dans une boîte bien après J+7, et la mosquée dirait à Brevo et à la messagerie du destinataire quelle mosquée il suit. Le lien court mène à la page, qui affiche le nom au plus jusqu'au lendemain de la prière.
   - **Désinscription en un clic** (R10) :
     - chaque email porte un lien « Ne plus recevoir ces emails » vers la page `/desinscription/{jeton}` (ADR 0005), avec un jeton signé, sans connexion ;
     - ouvrir la page ne change rien ; son bouton coupe le repli et le canal email du compte, et propose la suppression du compte. Un scanner de liens ne peut donc pas désinscrire quelqu'un ;
     - les en-têtes `List-Unsubscribe` et `List-Unsubscribe-Post` (RFC 8058) pointent vers la route `POST` de l'API, pour la désinscription depuis la messagerie.
   - **Emails internes** (équipe et publisher : retrait, signalement, masquage du nom) : un lien vers le portail ou l'admin, la mosquée et la date. Jamais le nom, ni le commentaire d'un signalement (ADR 0003, pré-mortem 1).
   - **Réglages Brevo** :
     - suivi des ouvertures et des clics **désactivé**, pour que le lien opaque ne soit pas réécrit vers un domaine de suivi ;
     - domaine d'envoi authentifié (SPF, DKIM, DMARC) ;
     - clé d'API dans une variable d'environnement.
7. **Heures silencieuses** (D3), une plage par compte en heure de Bruxelles (ADR 0003).
   - Le push part quand même tout de suite, car une janaza après Fajr ne peut pas attendre le matin. L'app l'affiche sur un canal sans son ni vibration.
   - Les emails ne sont jamais retardés.
8. **Mises à jour, report, retrait et masquage du nom.**
   - **Corrections** : la première correction d'une annonce publiée envoie un push « mise à jour » aux destinataires d'origine, plus aux nouveaux abonnés concernés si la mosquée a changé. Le push garde le même `collapse_key`, et `update_pushed_at` est posé. Les corrections suivantes ne sont pas poussées. L'app et la page montrent toujours la dernière version.
   - **Report de la date** (décision du fondateur, ADR 0003, point 5) : chaque report envoie un seul push « mise à jour », même si une correction a déjà été poussée. Une personne qui viendrait à l'ancienne date manquerait la prière. Les reports sont rares et bornés par la base.
   - Les comptes qui avaient reçu l'annonce par email (canal email ou repli) reçoivent la mise à jour par email, avec les mêmes règles de contenu.
   - Une correction de l'orthographe du nom n'est pas poussée : la notification ne porte pas le nom.
   - **Le retrait et le passage à l'anonymat sont signalés aux téléphones, sans notification visible** (R1).
     - Le service envoie aux appareils des destinataires d'origine le même message data `{"a": "<uuid>"}`, avec la même `collapse_key`, en priorité normale. Au retrait, les lignes `delivery` ne sont supprimées qu'après cet envoi (ADR 0003, point 6).
     - L'app rappelle alors l'API. Sur un 404 ou un 410, elle retire la notification et efface l'annonce de son cache. Sur une annonce devenue anonyme, elle remplace le contenu en cache.
     - Ce message n'affiche rien (N1).
   - La fin d'affichage du nom au lendemain de la prière n'est pas signalée : l'app applique elle-même l'échéance transmise par l'API (point 11).
   - Le passage de rattrapage, le repli email et la mise à jour ne traitent que les annonces `PUBLISHED` dont `now() < expires_at`.
9. **Mesure et alerte** (N14, M2-34).
   - **Mesures** : pour chaque annonce, l'heure à laquelle tous les envois FCM ont été acceptés, le nombre de destinataires, les accusés reçus en moins de 2 minutes et les emails envoyés. À l'expiration, ces compteurs restent sur l'annonce, et les lignes `delivery` sont supprimées (ADR 0003).
   - **Alertes** : si des envois restent en attente 2 minutes après la publication, ou si la part d'accusés en 2 minutes passe sous un seuil fixé après la bêta.
   - Les logs ne contiennent que des nombres. Jamais de jeton d'appareil, d'email ni d'identifiant de compte.
10. **Tables.**
    - `device` reprend celle de StageKamp telle quelle : un jeton par ligne, suppression après 270 jours sans être vu, ou quand FCM déclare le jeton invalide.
    - `delivery` contient :
      - `announcement_id` et `account_id` (suppression en cascade) ;
      - `channel`, statut, nombre de tentatives et raison d'échec, sur le modèle de `notification` dans StageKamp ;
      - `push_sent_at`, `received_at` et `email_sent_at`.
11. **Cache local de l'app** (R1, N4).
    - L'app garde une annonce au plus jusqu'à son `expiresAt`, et son nom au plus jusqu'à `nameVisibleUntil`. Elle prend ces échéances dans la réponse de l'API, et ne les recalcule pas.
    - Une tâche locale (WorkManager) efface le nom puis l'annonce à ces heures, même sans réseau. L'écran n'affiche jamais un nom après `nameVisibleUntil`, même si la tâche est en retard.
    - L'app revalide chaque annonce en cache à l'ouverture.
    - Les réponses d'API qui portent une annonce ont l'en-tête `Cache-Control: no-store`, pour que le cache HTTP du client ne les garde pas.
    - Le cache est exclu de toute sauvegarde Android (ADR 0007).

### Pourquoi pas les topics FCM

- **Zones** : un topic par commune obligerait chaque téléphone à s'abonner à la liste des communes du rayon, puis à la resynchroniser. Un rayon autour d'un lieu de prière ne s'exprime pas en topics.
- **Repli et mesure** : un message de topic n'a pas de résultat par destinataire. Impossible de savoir qui n'a rien reçu, donc impossible d'envoyer l'email de repli (N14) ou de mesurer les 95 %.
- **Article 9** : l'abonnement à un topic se fait chez Google. Le lien entre un appareil et une mosquée suivie partirait hors UE (ADR 0007).
- **Langue et heures silencieuses** : ce sont des réglages par personne. Un message de topic est le même pour tous.
- **Latence** : la documentation Firebase présente l'envoi par topic comme optimisé pour le débit plutôt que pour la latence, et recommande les jetons d'appareil pour une livraison rapide.

## Alternatives considérées

- **Topics FCM** (plan, section 8) : voir ci-dessus.
- **Envoyer chaque annonce à tous les appareils, avec un filtrage dans l'app** : le serveur ne connaîtrait aucun abonnement, ce qui serait idéal pour l'article 9. Mais il ne saurait pas qui devait recevoir l'annonce, donc pas de repli email (N14). Le canal email seul (D3) deviendrait impossible.
- **Nom consenti dans la notification**, avec un message d'annulation et `VISIBILITY_SECRET` (option B de la revue, R1) : les montres et les apps qui lisent les notifications copient le texte avant toute annulation, parfois dans le cloud de leur éditeur. Écartée par le fondateur.
- **`ttl` jusqu'à la fin du jour de la prière** (version initiale) : il évitait d'afficher une janaza passée, mais révélait la date de la prière à Google (R20). L'app filtre elle-même.
- **Mosquée dans l'email** (version initiale) : elle révélait à Brevo et à la messagerie du destinataire la mosquée suivie (R10). Écartée par le fondateur.
- **Ne pousser que la première mise à jour, report de date compris** : une personne qui ne regarde que ses notifications viendrait à l'ancienne date.
- **SDK Firebase Admin** : écarté pour les mêmes raisons que dans StageKamp (ADR 0008 de StageKamp) : dépendance lourde, et message réel masqué.
- **Postmark pour l'email** : société américaine, contraire à N8. Brevo est français.
- **SMS en repli** : coûteux, et il faudrait stocker un numéro de téléphone pour chaque abonné.
- **Push sans FCM** (UnifiedPush, ntfy) : il faut une app de distribution sur le téléphone, ce qu'on ne peut pas demander à une famille en deuil.
- **Retarder le push pendant les heures silencieuses** : une annonce faite à 23 h pour une prière à l'aube arriverait après la prière.

## Conséquences

- **Avantages** :
  - Une seule boucle serveur, déjà écrite et testée dans StageKamp.
  - Aucune donnée d'annonce ni d'abonnement chez Google, ni la date de la prière.
  - Le nom d'un défunt n'est jamais dans une notification ni dans un email, donc ni sur un écran verrouillé, ni sur une montre, ni dans une boîte mail.
  - Un retrait ou un masquage atteint aussi les notifications et le cache des téléphones que nous contrôlons.
  - Chaque annonce a une mesure de diffusion, et le repli email part automatiquement.
- **Inconvénients et points de vigilance**, dont ceux du pré-mortem du 2026-10-28 :
  - **Débit** : environ 4 500 appareils pour 3 000 abonnés, donc autant d'appels HTTP par annonce. Avec une trentaine d'envois en parallèle, la diffusion devrait tenir en moins d'une minute. À mesurer en M3-14. Un retrait ou un masquage envoie autant de messages silencieux, ce qui reste rare.
  - **Économiseurs de batterie des constructeurs** : certains téléphones retardent ou bloquent les messages data. Ils n'accusent pas réception, et leurs comptes recevront souvent l'email de repli. C'est le rôle du repli, mais le volume d'emails sera plus élevé que prévu.
  - **Quota Brevo** : l'offre gratuite est limitée à 300 emails par jour (à revérifier en M2-33). Une panne de FCM avec 3 000 abonnés la dépasserait au moment précis où le repli sert. Il faut une offre payante dimensionnée sur le nombre d'abonnés (N15) et une alerte avant la limite.
  - **Afflux d'appels** : tous les téléphones appellent l'accusé de réception dans les secondes qui suivent. L'appel est authentifié et lit une seule ligne. La limite de débit se fait par compte, pas par adresse IP, car le NAT des opérateurs mobiles regroupe beaucoup de téléphones derrière une seule IP.
  - **Repli « en trop »** : un téléphone qui a reçu le push mais n'a pas pu joindre l'API reçoit aussi l'email. C'est acceptable, car il n'avait pas pu afficher le contenu non plus.
  - **Email moins parlant** : sans le nom de la mosquée, l'abonné doit ouvrir le lien pour savoir où a lieu la prière. C'est le prix de la décision du fondateur.
  - **Ce qui sort vers les sous-traitants** : Brevo et le fournisseur de messagerie du destinataire apprennent qu'il utilise Janaza et la date d'une janaza, jamais la mosquée ni le nom du défunt. Le registre le décrit (L-01).
  - **Téléphone hors ligne** : il garde une annonce retirée dans son cache jusqu'à ce qu'il joigne l'API, au plus jusqu'à `expiresAt`. C'est un risque résiduel.
  - **Heures silencieuses** : un email peut sonner la nuit sur le téléphone d'un abonné. À revoir après la bêta.
  - **Tests** :
    - en e2e, le faux FCM de StageKamp sert tel quel ; il vérifie que les messages ne portent que l'UUID et un `ttl` fixe ;
    - un faux Brevo est à ajouter au harnais (M2-35) ; il vérifie l'absence de nom et de mosquée, et les en-têtes de désinscription ;
    - le test canari de l'ADR 0003 couvre les deux ;
    - l'horloge pilotée couvre les 2 minutes, la fin du jour de la prière et le report.

    Un vrai projet Firebase avec son compte de service n'est nécessaire que pour les essais sur appareil (M3-10).
- **Écarts avec la revue privacy** :
  - R1 : la notification suit le format décidé par le fondateur (« Prière de janaza — <mosquée>, après <prière> »), au lieu de la formule anonyme proposée. Elle disparaît à la fin du jour de la prière plutôt qu'à `expires_at`, puisqu'elle ne sert plus après.
  - R10 : la mosquée n'est jamais dans l'email (décision du fondateur, question 6 de la revue).
  - Report de date : poussé à chaque report, ce que la revue ne prévoyait pas, puisque la date était alors figée.
