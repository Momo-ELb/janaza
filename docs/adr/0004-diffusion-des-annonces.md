# ADR 0004 — Diffusion des annonces : push FCM par appareil, accusés de réception, repli email Brevo

- **Statut** : acceptée (décision du 2026-10-28)
- **Date** : 2026-10-28
- **Exigences liées** : C3, C5, C6, D1, D3, N1, N5, N8, N14, section 7 du plan (flux, étapes 4 et 5), ADR 0003, ADR 0007, ADR 0008 de StageKamp

## Contexte

Une annonce publiée doit arriver chez les abonnés de la zone (commune + rayon) et chez ceux de la mosquée (C3), dans la langue de chacun. N14 exige que 95 % des annonces soient délivrées en moins de 2 minutes, avec un repli par email si le push échoue. Une correction de l'heure ou du lieu déclenche **une seule** notification « mise à jour » (flux, étape 5).

La section 8 du plan prévoyait des **topics FCM** par zone et par organisation, « sans boucle serveur ». Les décisions du 2026-10-28 (section 14 du plan) les remplacent par un envoi par appareil, pour trois raisons :
- un topic ne sait pas faire « commune + rayon » ;
- un topic ne dit pas quel abonné n'a rien reçu, ce dont le repli email a besoin ;
- un topic confie à Google le lien entre un appareil et une mosquée, donc une donnée de l'article 9 (ADR 0003).

StageKamp envoie déjà ses alertes par l'API HTTP v1 de FCM, un message de type data par appareil, avec des accusés de réception (ADR 0008 de StageKamp, M1-10). Ce code est repris (ADR 0001).

Volumes visés la première année (section 9 du plan) : 3 000 abonnés, 20 mosquées et 5 pompes funèbres, de 2 à 10 annonces par mosquée et par mois.

## Décision

1. **Diffusion désactivée par défaut.** `ANNOUNCEMENT_BROADCAST_ENABLED=false` tant que M2-23 n'a pas validé la modération et l'expiration de bout en bout (`CLAUDE.md`). Sans ce drapeau, une annonce publiée est visible dans le flux et sur sa page, mais rien n'est envoyé.
2. **Déclenchement au passage à `PUBLISHED`**, directement ou après l'approbation de l'équipe.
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
   - Le canal d'un compte est le push si au moins un de ses abonnements concernés est en push et qu'il a un appareil. Sinon, c'est l'email, si le compte en a un.
4. **Push par appareil, avec l'identifiant de l'annonce seulement.**
   - Le client FCM de StageKamp envoie un message par appareil : `{"message": {"token": …, "data": {"a": "<uuid de l'annonce>"}, "android": {"priority": "HIGH", "collapse_key": "<uuid de l'annonce>", "ttl": …}}}`.
   - Il n'y a ni bloc `notification`, ni `analytics_label`, ni texte, ni nom.
   - **Durée de vie** : jusqu'à la fin du jour de la prière (23:59 à Bruxelles). Un téléphone resté éteint ne reçoit pas une janaza déjà passée.
   - **Même `collapse_key` pour l'annonce et sa mise à jour** : un téléphone hors ligne n'en reçoit qu'une, et l'app affiche de toute façon la dernière version.
   - Envoi en parallèle borné, sur des threads virtuels, comme dans StageKamp.
5. **Accusé de réception et récupération du contenu en un seul appel.**
   - À la réception du message, l'app appelle `POST /api/v1/me/deliveries/{announcementId}/receipt`, sur le modèle de `/me/notifications/{id}/receipt` dans StageKamp. Cet appel authentifié enregistre la première heure de réception et renvoie le contenu de l'annonce.
   - L'app construit alors la notification dans la langue du compte : la formule anonyme ou le nom consenti, la mosquée, la prière, la date.
   - **Sur l'écran verrouillé**, seule une version publique sans nom s'affiche (`VISIBILITY_PRIVATE` avec une version publique).
   - **L'app affiche toujours une notification** pour chaque message de priorité haute, éventuellement silencieuse. Sinon, Android et FCM déclassent la priorité des messages de l'app.
6. **Repli email par Brevo** (UE), par l'API transactionnelle v3, appelée avec le `RestClient` de Spring, sans SDK.
   - **Quand** : un passage toutes les 30 secondes envoie l'email si :
     - le push est parti depuis au moins 2 minutes ;
     - aucun appareil du compte n'a accusé réception ;
     - aucun email n'est déjà parti ;
     - le jour de la prière n'est pas terminé ;
     - le compte a un email et n'a pas désactivé le repli.

     Les abonnements en canal email reçoivent l'email tout de suite, sans attendre.
   - **Contenu** : la mosquée, la date, la prière, l'heure estimée et le lien court de la page, dans la langue du compte. **Jamais le nom du défunt** : un email reste dans une boîte mail bien après J+7 (pré-mortem de l'ADR 0003).
   - **Réglages Brevo** :
     - suivi des ouvertures et des clics **désactivé**, pour que le lien opaque ne soit pas réécrit vers un domaine de suivi ;
     - domaine d'envoi authentifié (SPF, DKIM, DMARC) ;
     - clé d'API dans une variable d'environnement.
7. **Heures silencieuses** (D3), une plage par compte en heure de Bruxelles (ADR 0003).
   - Le push part quand même tout de suite, car une janaza après Fajr ne peut pas attendre le matin. L'app l'affiche sur un canal sans son ni vibration.
   - Les emails ne sont jamais retardés.
8. **Une seule mise à jour poussée.**
   - La première correction d'une annonce publiée envoie un push aux destinataires d'origine, plus aux nouveaux abonnés concernés si la mosquée a changé. Le push garde le même `collapse_key`, et `update_pushed_at` est posé.
   - Les corrections suivantes ne sont pas poussées. L'app et la page montrent toujours la dernière version.
   - **Le retrait n'est pas poussé** : l'app ne montre plus l'annonce, et la page affiche « annonce retirée » (ADR 0005).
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

### Pourquoi pas les topics FCM

- **Zones** : un topic par commune obligerait chaque téléphone à s'abonner à la liste des communes du rayon, puis à la resynchroniser. Un rayon autour d'un lieu de prière ne s'exprime pas en topics.
- **Repli et mesure** : un message de topic n'a pas de résultat par destinataire. Impossible de savoir qui n'a rien reçu, donc impossible d'envoyer l'email de repli (N14) ou de mesurer les 95 %.
- **Article 9** : l'abonnement à un topic se fait chez Google. Le lien entre un appareil et une mosquée suivie partirait hors UE (ADR 0007).
- **Langue et heures silencieuses** : ce sont des réglages par personne. Un message de topic est le même pour tous.
- **Latence** : la documentation Firebase présente l'envoi par topic comme optimisé pour le débit plutôt que pour la latence, et recommande les jetons d'appareil pour une livraison rapide.

## Alternatives considérées

- **Topics FCM** (plan, section 8) : voir ci-dessus.
- **Envoyer chaque annonce à tous les appareils, avec un filtrage dans l'app** : le serveur ne connaîtrait aucun abonnement, ce qui serait idéal pour l'article 9. Mais il ne saurait pas qui devait recevoir l'annonce, donc pas de repli email (N14). Le canal email seul (D3) deviendrait impossible.
- **SDK Firebase Admin** : écarté pour les mêmes raisons que dans StageKamp (ADR 0008 de StageKamp) : dépendance lourde, et message réel masqué.
- **Postmark pour l'email** : société américaine, contraire à N8. Brevo est français.
- **SMS en repli** : coûteux, et il faudrait stocker un numéro de téléphone pour chaque abonné.
- **Push sans FCM** (UnifiedPush, ntfy) : il faut une app de distribution sur le téléphone, ce qu'on ne peut pas demander à une famille en deuil.
- **Retarder le push pendant les heures silencieuses** : une annonce faite à 23 h pour une prière à l'aube arriverait après la prière.

## Conséquences

- **Avantages** :
  - Une seule boucle serveur, déjà écrite et testée dans StageKamp.
  - Aucune donnée d'annonce ni d'abonnement chez Google.
  - Chaque annonce a une mesure de diffusion, et le repli email part automatiquement.
- **Inconvénients et points de vigilance**, dont ceux du pré-mortem du 2026-10-28 :
  - **Débit** : environ 4 500 appareils pour 3 000 abonnés, donc autant d'appels HTTP par annonce. Avec une trentaine d'envois en parallèle, la diffusion devrait tenir en moins d'une minute. À mesurer en M3-14.
  - **Économiseurs de batterie des constructeurs** : certains téléphones retardent ou bloquent les messages data. Ils n'accusent pas réception, et leurs comptes recevront souvent l'email de repli. C'est le rôle du repli, mais le volume d'emails sera plus élevé que prévu.
  - **Quota Brevo** : l'offre gratuite est limitée à 300 emails par jour (à revérifier en M2-33). Une panne de FCM avec 3 000 abonnés la dépasserait au moment précis où le repli sert. Il faut une offre payante dimensionnée sur le nombre d'abonnés (N15) et une alerte avant la limite.
  - **Afflux d'appels** : tous les téléphones appellent l'accusé de réception dans les secondes qui suivent. L'appel est authentifié et lit une seule ligne. La limite de débit se fait par compte, pas par adresse IP, car le NAT des opérateurs mobiles regroupe beaucoup de téléphones derrière une seule IP.
  - **Repli « en trop »** : un téléphone qui a reçu le push mais n'a pas pu joindre l'API reçoit aussi l'email. C'est acceptable, car il n'avait pas pu afficher le contenu non plus.
  - **Ce qui sort vers les sous-traitants** : l'email révèle la mosquée suivie à Brevo et au fournisseur de messagerie du destinataire, jamais le nom du défunt. Le registre le décrit (L-01).
  - **Heures silencieuses** : un email peut sonner la nuit sur le téléphone d'un abonné. À revoir après la bêta.
  - **Tests** :
    - en e2e, le faux FCM de StageKamp sert tel quel ;
    - un faux Brevo est à ajouter au harnais (M2-35) ;
    - l'horloge pilotée couvre les 2 minutes et la fin du jour de la prière.

    Un vrai projet Firebase avec son compte de service n'est nécessaire que pour les essais sur appareil (M3-10).
