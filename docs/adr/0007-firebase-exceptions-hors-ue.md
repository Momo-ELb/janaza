# ADR 0007 — Firebase Auth et FCM, exceptions hors UE, et Sentry encadré

- **Statut** : acceptée (décision du 2026-10-28)
- **Révisé** : 2026-10-28, après la revue privacy (docs/legal/revue-adr-0003-0007.md) et les décisions du fondateur (section 14 du plan)
- **Date** : 2026-10-28
- **Exigences liées** : C3, D1, D2, F4, N1, N5, N6, N8, N9, N13, N16, section 8 du plan (Auth, Push, Observabilité), ADR 0003, ADR 0004, ADR 0005, ADR 0003 et 0006 de StageKamp

## Contexte

N8 exige un hébergement et un traitement dans l'Union européenne. La section 8 du plan retient pourtant deux services de Google :
- **Firebase Authentication**, pour des comptes légers : lien par email et Google, Apple en V2 ;
- **Firebase Cloud Messaging**, en pratique le seul canal de push sur Android.

StageKamp a fait le même choix et l'a documenté comme une exception (ADR 0003 de StageKamp). Ses vérifications de jetons et son envoi FCM sont repris ici (ADR 0001).

Janaza est plus sensible que StageKamp. **Le simple fait d'avoir un compte** dans une app d'annonces de janaza rend probable une appartenance religieuse (article 9 du RGPD, ADR 0003). Les annonces portent parfois le nom d'un défunt.

La revue privacy du 2026-10-28 (R5, R9, R11, R13, R20) a montré :
- que des données pouvaient partir chez Google par des chemins que cet ADR ne décrivait pas : la sauvegarde Android de l'app, l'initialisation de Firebase au premier lancement, et une suppression du compte laissée à l'app ;
- que **Sentry**, prévu par le plan (« Sentry EU »), est une société américaine. Son stockage dans l'UE n'exclut pas un accès depuis les États-Unis : ce n'est donc pas un prestataire UE comme Brevo ;
- que **Grafana Cloud**, prévu par le plan, n'était décrit nulle part. Le fondateur l'a écarté pour la V1.

## Décision

1. **Prestataires hors UE ou de droit américain.**

   | Prestataire | Ce qu'il traite | Statut et garanties |
   | --- | --- | --- |
   | Firebase Authentication (Google) | Comptes : email, UID, IP de connexion (point 3) | **Exception** : traitement aux États-Unis. Cadre UE–USA (DPF) et clauses contractuelles types de Google |
   | Firebase Cloud Messaging (Google) | Jetons d'appareil et charge utile réduite à l'UUID d'une annonce (point 3) | **Exception** : service mondial. Même cadre |
   | Sentry (Functional Software, Inc., États-Unis) | Erreurs du backend et du portail, nettoyées (point 8) | **Exception encadrée** : stockage dans la région UE (Allemagne), mais un accès depuis les États-Unis reste possible (support, sous-traitants ultérieurs). DPA de Sentry et clauses contractuelles types ; certification DPF à vérifier en L-01 |
   | Google Play (Google) | Distribution de l'app, rapports de plantage d'Android vitals, page de suppression de compte exigée par Play | Hors de notre choix : Google y est en partie responsable distinct. Déclaré dans la politique de confidentialité et le formulaire « Sécurité des données » (M3-13) |
   | GitHub, Inc. (États-Unis) | Code, CI, données fictives seulement | Aucune donnée d'utilisateur (garde de CI, M2-07) |

   - Ces exceptions sont décrites dans le registre des traitements, la politique de confidentialité en quatre langues et la DPIA (L-01).
   - **Pas en V1** (décisions du fondateur) : ni CDN, ni Cloudflare en proxy devant Janaza (ADR 0005), ni Grafana Cloud (point 8).
   - **Toute nouvelle exception hors UE demande un nouvel ADR.**
2. **Un projet Firebase propre à Janaza**, distinct de celui de StageKamp : pas de base d'utilisateurs commune, pas de lien possible entre un parent de StageKamp et un abonné de Janaza.
   - **Deux comptes de service, chacun avec une seule clé** (R9) :
     - l'un n'a que le droit d'envoi FCM (`cloudmessaging.messages.create`, ADR 0008 de StageKamp) ;
     - l'autre n'a que la lecture et la suppression des utilisateurs Firebase (`firebaseauth.users.get` et `firebaseauth.users.delete`, rôle personnalisé à vérifier en M2-31), pour la suppression garantie et le rapprochement mensuel (point 6).
3. **Ce qui arrive chez Google** :

   | Service | Données | Qui |
   | --- | --- | --- |
   | Firebase Auth | Adresse email, UID Firebase, dates de création et de dernière connexion. Pour une connexion Google : l'identifiant du compte Google, plus le nom affiché et la photo que Google fournit. Adresse IP et navigateur des requêtes de connexion. Le texte de l'email de connexion, envoyé par Firebase | Abonnés, publishers, équipe |
   | Firebase Auth (SDK JavaScript du portail) | Les requêtes de connexion du navigateur vers les services d'identité de Google | Publishers, équipe |
   | FCM | Jeton d'enregistrement de chaque installation, identifiant Firebase Installations et métadonnées de l'app (nom du package, version, version d'Android) | Abonnés en push, après leur consentement (point 5) |
   | FCM | Pour chaque envoi : le jeton visé, l'heure, le `ttl` (fixe pour tous les messages), la `collapse_key` (l'UUID de l'annonce) et une charge utile réduite à l'**UUID de l'annonce** (ADR 0004) | Abonnés en push |
   | Google Play (Android vitals) | Rapports de plantage, si l'utilisateur partage ses diagnostics avec Google. Aucun nom n'y figure : le `toString()` des objets qui portent un nom le masque (ADR 0003, point 1) | Utilisateurs de l'app |

   Google peut donc savoir qu'une personne a un compte Janaza, et qu'un groupe d'appareils a reçu un message au même moment. L'UUID v7 de l'annonce lui donne aussi l'heure de création de l'annonce : risque résiduel accepté, comme dans StageKamp. La DPIA traite ces inférences.
4. **Ce qui n'arrive jamais chez Google** :
   - **aucune donnée de défunt** : ni nom, ni genre, ni mosquée, ni date, ni heure, ni lieu d'inhumation. L'app récupère le contenu sur l'API, dans l'UE, et la notification qu'elle affiche ne porte jamais le nom (ADR 0004). Le `ttl` est fixe, pour ne pas révéler la date de la prière (R20) ;
   - **aucune donnée de famille** : ni état de la checklist, ni prénoms, ni partage, ni sauvegarde de l'app (point 5). Le partage est chiffré, et sa clé ne quitte pas le lien (ADR 0003) ;
   - **aucune mesure d'usage** : les compteurs de checklists (F4) vont à notre API seulement, avec l'accord de la personne (ADR 0003) ;
   - **aucun abonnement** : ni zone, ni mosquée suivie, ni langue, ni heures silencieuses. Pas de topics FCM (ADR 0004) ;
   - ni rôle, ni organisation d'un publisher, ni signalement.
5. **SDK Firebase réduits au minimum, et rien avant le consentement.**
   - Dans l'app : Auth et Messaging seulement (Firebase BoM, `docs/VERSIONS.md`). Pas d'Analytics, de Crashlytics, de Performance, de Remote Config, d'In-App Messaging ni de Dynamic Links. L'export des statistiques de livraison vers BigQuery reste désactivé.
   - Dans le portail : Auth seulement.
   - Dans le backend : aucun SDK. Les jetons sont vérifiés avec les clés publiques (ADR 0006 de StageKamp), FCM est appelé par HTTP (ADR 0008 de StageKamp), et la suppression d'utilisateurs passe par l'API REST Identity Toolkit (point 6).
   - **Rien ne part vers Firebase avant le consentement** (R11).
     - Le manifeste déclare `firebase_messaging_auto_init_enabled=false` et `firebase_analytics_collection_deactivated=true`.
     - L'app n'appelle `FirebaseMessaging.getToken()` qu'après la création du compte et le consentement de l'article 9.
     - Une famille qui n'utilise que le parcours des 72 heures, la carte et l'annuaire ne contacte jamais Firebase.
     - Un test sur le manifeste fusionné le vérifie en CI, et M3-09 contrôle qu'aucun appel vers les domaines de Firebase ne part au premier lancement.
   - **Aucune sauvegarde de l'app chez Google** (R5).
     - Le manifeste déclare `android:allowBackup="false"`, et des `android:dataExtractionRules` qui excluent tous les domaines de `cloud-backup` et de `device-transfer`. Depuis Android 12, `allowBackup="false"` ne coupe pas à lui seul le transfert d'un appareil à l'autre.
     - Sont ainsi exclus : l'état de la checklist et ses prénoms, les clés de partage, le cache des annonces avec leurs noms, et l'accord pour les compteurs.
     - Le même test du manifeste fusionné le vérifie en CI.
6. **Consentement avant la création du compte, et suppression garantie par le serveur.**
   - L'écran qui précède la connexion dit que Google conserve l'email du compte. Il demande aussi le consentement explicite de l'article 9 (ADR 0003).
   - **Supprimer son compte** (un tap, N9) supprime le compte en base et ses appareils. L'app appelle ensuite `FirebaseMessaging.deleteToken()` et `FirebaseInstallations.delete()`, puis se déconnecte et efface ses données locales.
   - **Le serveur garantit la suppression chez Google** (R9).
     - Dans `DELETE /me`, le backend supprime lui-même l'utilisateur Firebase par l'API Identity Toolkit (`accounts:delete`), avec le second compte de service.
     - En cas d'échec, l'UID passe dans une file de reprise en base. Il en est retiré dès que Google confirme la suppression.
     - La suppression pour inactivité (ADR 0003, point 7) et la page web de suppression exigée par Google Play suivent le même chemin. Cette page demande une connexion, comme le portail, puis appelle `DELETE /me`. Elle est servie avec le portail (`/web-admin`), qui charge déjà le SDK Firebase Auth, jamais sur les pages d'annonce (ADR 0005).
   - **Rapprochement mensuel** : on compare les utilisateurs Firebase aux comptes en base, et on supprime les orphelins de plus de 24 heures (connexion abandonnée avant la création du compte).
   - Google efface ensuite ses sauvegardes dans le délai de ses conditions (180 jours selon la revue, à vérifier en L-01). La politique de confidentialité le dit.
7. **Comptes de l'équipe** : connexion Google, avec la validation en deux étapes activée sur le compte Google. Un admin a accès à toutes les annonces. Le rôle reste porté en base (ADR 0003).
8. **Observabilité et autres prestataires.**
   - **Sentry** (Functional Software, Inc., États-Unis) est gardé, comme exception encadrée (point 1), dans sa région UE et dans un projet propre à Janaza (ADR 0001). Le transfert est réduit au minimum (R13) :
     - backend et portail seulement : ni la page publique d'annonce (CSP, ADR 0005), ni l'app en V1 ;
     - `sendDefaultPii` désactivé ; ni corps de requête, ni en-têtes, ni chaîne de requête ; URL réduites au gabarit de la route ;
     - fil d'Ariane limité à la navigation et aux requêtes HTTP, en gabarit de route ; ni console, ni clics ;
     - Session Replay, profilage et traces de performance désactivés ;
     - nettoyage côté serveur activé, avec des règles pour `deceased`, `display`, `name`, `token`, `email` et `comment` ;
     - rétention des événements réglée au minimum que permet l'offre, et notée au registre.
   - **Brevo** (France) est un sous-traitant UE. Il ne reçoit ni nom de défunt, ni nom de mosquée (ADR 0004).
   - **Pas de Grafana Cloud en V1** (décision du fondateur). Les journaux restent sur le VPS, avec la rotation des journaux du moteur de conteneurs. Envoyer des journaux ou des métriques à un service externe demande un nouvel ADR.
   - **Monitoring d'uptime externe** (N13) : un fournisseur de l'UE, choisi en M2-38 (décision du fondateur). Il ne sonde que `/health` et une page cimetière statique, jamais une page d'annonce ni un lien secret.
   - **GitHub** n'héberge que du code et des données fictives (garde de CI).
   - **Cloudflare**, utilisé devant StageKamp, n'est **pas** placé devant Janaza en V1. Les hôtes de Janaza sont en DNS seul (ADR 0005).

## Alternatives considérées

- **Authentification maison** : lien de connexion envoyé par Brevo, et vérification du jeton Google pour la connexion Google. Les emails resteraient dans l'UE, mais la connexion Google passe de toute façon par Google. Cela coûterait 1 à 2 jours, et une surface de sécurité de plus à maintenir seul. Écartée pour la V1. La sortie reste possible, puisque `account` est la référence et que l'UID Firebase n'est qu'un identifiant externe (ADR 0003 de StageKamp).
- **Keycloak ou Spring Authorization Server** : un serveur d'identité de plus à exploiter, contraire à N15.
- **Push sans Google** (UnifiedPush, ntfy) : il faut une app de distribution sur le téléphone, ce qu'on ne peut pas demander à une famille en deuil.
- **Pas de push, seulement des emails** : moins de données chez Google, mais une notification par email n'arrive pas de façon fiable en moins de 2 minutes la nuit (N14).
- **Suppression chez Google par l'app seule** (version initiale, comme StageKamp) : `user.delete()` échoue si la connexion est trop ancienne, si le réseau coupe, si l'app est tuée, et n'existe pas pour une demande faite par la page web (R9). L'app n'appelle plus `user.delete()` : le serveur le fait, sans exiger de reconnexion.
- **Suivi d'erreurs auto-hébergé sur le VPS** (Sentry auto-hébergé, GlitchTip ou Bugsink, compatibles avec les SDK Sentry) : aucune société américaine. Mais c'est un conteneur et une base de plus à exploiter, à sauvegarder et à mettre à jour seul, dans le budget mémoire de N15 (le Sentry auto-hébergé officiel demande à lui seul plusieurs Go de mémoire), et un écart avec StageKamp (ADR 0001). À reconsidérer si l'avocat conclut que le transfert vers Sentry ne peut pas être encadré (question 12 de la revue).
- **Aucun suivi d'erreurs externe** : les journaux du VPS seulement. Un développeur seul ne verrait pas une erreur nouvelle sans aller la chercher (N13).
- **Sentry présenté comme un prestataire UE** (version initiale) : inexact tant qu'un accès depuis les États-Unis reste possible (R13).
- **Grafana Cloud** (plan, section 8) : un sous-traitant américain de plus, pour un besoin que les journaux du VPS couvrent en V1.

## Conséquences

- **Avantages** :
  - Une authentification fiable et un canal de push unique, déjà intégrés et testés dans StageKamp.
  - Le contenu sensible (défunts, familles, abonnements, usage des checklists) reste dans l'UE, et rien ne part vers Firebase pour une famille sans compte.
  - La suppression chez Google ne dépend plus de l'app.
  - Chaque prestataire hors UE est nommé, avec ce qu'il reçoit.
- **Inconvénients** :
  - L'email, l'UID et l'existence même d'un compte Janaza sont chez Google, avec l'inférence religieuse qu'ils permettent. Le registre, la politique de confidentialité en quatre langues et la DPIA doivent le dire explicitement.
  - Pour une connexion Google, Firebase stocke le nom affiché et la photo du compte Google. Janaza ne les lit pas et ne les copie pas en base, mais ils existent chez Google : la politique de confidentialité le dit.
  - Si l'app est désinstallée avant la suppression du compte, l'identifiant Firebase Installations reste chez Google selon ses propres règles : risque résiduel noté dans la DPIA.
  - Le second compte de service peut lire la liste des utilisateurs Firebase, donc leurs emails. Sa clé est un secret du VPS, au même titre que l'accès à la base, qui contient déjà la plupart de ces emails.
  - Pas de sauvegarde de l'app : un changement de téléphone perd la checklist en cours. Le compte et les abonnements, gardés sur le serveur, restent.
  - Sentry reste un transfert à encadrer : DPA, clauses contractuelles types, et une réponse de l'avocat (question 12 de la revue). Il ne coûte rien de plus que dans StageKamp (même offre, même configuration).
  - Sans Sentry dans l'app en V1, les plantages ne se voient que dans Android vitals.
  - On dépend d'un fournisseur. Un changement des conditions de Google, ou une invalidation du DPF, obligerait à activer la sortie décrite plus haut.
- **Écarts avec la revue privacy** :
  - R9 : l'app n'appelle plus `user.delete()`, puisque le serveur le fait. Le second compte de service peut aussi lire les utilisateurs, ce qu'exige le rapprochement mensuel.
  - R13 : Sentry est rangé parmi les exceptions, et pas seulement « encadré au point 8 », pour que la liste des prestataires hors UE soit complète.
  - La suppression garantie par le serveur est une amélioration à porter dans StageKamp, dont la revue M1-08 (R5) a relevé le même risque (ADR 0001).
