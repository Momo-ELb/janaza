# ADR 0007 — Firebase Auth et FCM, seules exceptions hors UE

- **Statut** : acceptée (décision du 2026-10-28)
- **Date** : 2026-10-28
- **Exigences liées** : C3, D1, D2, N5, N6, N8, N9, section 8 du plan (Auth, Push), ADR 0003, ADR 0004, ADR 0003 et 0006 de StageKamp

## Contexte

N8 exige un hébergement et un traitement dans l'Union européenne. La section 8 du plan retient pourtant deux services de Google :
- **Firebase Authentication**, pour des comptes légers : lien par email et Google, Apple en V2 ;
- **Firebase Cloud Messaging**, en pratique le seul canal de push sur Android.

StageKamp a fait le même choix et l'a documenté comme une exception (ADR 0003 de StageKamp). Ses vérifications de jetons et son envoi FCM sont repris ici (ADR 0001).

Janaza est plus sensible que StageKamp. **Le simple fait d'avoir un compte** dans une app d'annonces de janaza rend probable une appartenance religieuse (article 9 du RGPD, ADR 0003). Les annonces portent parfois le nom d'un défunt.

## Décision

1. **Firebase Authentication et FCM sont les deux seules exceptions hors UE** de Janaza. Elles sont décrites dans le registre des traitements, la politique de confidentialité en quatre langues et la DPIA (L-01). Elles sont encadrées par le cadre UE–USA (DPF) et les clauses contractuelles types de Google.
2. **Un projet Firebase propre à Janaza**, distinct de celui de StageKamp : pas de base d'utilisateurs commune, pas de lien possible entre un parent de StageKamp et un abonné de Janaza. Le compte de service n'a que le droit d'envoi FCM (ADR 0008 de StageKamp).
3. **Ce qui arrive chez Google** :

   | Service | Données | Qui |
   | --- | --- | --- |
   | Firebase Auth | Adresse email, UID Firebase, dates de création et de dernière connexion. Pour une connexion Google : l'identifiant du compte Google, plus le nom affiché et la photo que Google fournit. Adresse IP et navigateur des requêtes de connexion. Le texte de l'email de connexion, envoyé par Firebase | Abonnés, publishers, équipe |
   | Firebase Auth (SDK JavaScript du portail) | Les requêtes de connexion du navigateur vers les services d'identité de Google | Publishers, équipe |
   | FCM | Jeton d'enregistrement de chaque installation, identifiant Firebase Installations et métadonnées de l'app (nom du package, version, version d'Android) | Abonnés en push |
   | FCM | Pour chaque envoi : le jeton visé, l'heure, et une charge utile réduite à l'**UUID de l'annonce** (ADR 0004) | Abonnés en push |

   Google peut donc savoir qu'une personne a un compte Janaza, et qu'un groupe d'appareils a reçu un message au même moment. La DPIA traite cette inférence.
4. **Ce qui n'arrive jamais chez Google** :
   - **aucune donnée de défunt** : ni nom, ni genre, ni mosquée, ni date, ni heure, ni lieu d'inhumation. L'app récupère le contenu sur l'API, dans l'UE (ADR 0004) ;
   - **aucune donnée de famille** : ni état de la checklist, ni prénoms, ni partage. Le partage est chiffré, et sa clé ne quitte pas le lien (ADR 0003) ;
   - **aucun abonnement** : ni zone, ni mosquée suivie, ni langue, ni heures silencieuses. Pas de topics FCM (ADR 0004) ;
   - ni rôle, ni organisation d'un publisher, ni signalement.
5. **SDK Firebase réduits au minimum.**
   - Dans l'app : Auth et Messaging seulement (Firebase BoM, `docs/VERSIONS.md`). Pas d'Analytics, de Crashlytics, de Performance, de Remote Config, d'In-App Messaging ni de Dynamic Links. La collecte Analytics est désactivée dans le manifeste. L'export des statistiques de livraison vers BigQuery reste désactivé.
   - Dans le portail : Auth seulement.
   - Dans le backend : aucun SDK. Les jetons sont vérifiés avec les clés publiques (ADR 0006 de StageKamp), et FCM est appelé par HTTP (ADR 0008 de StageKamp).
6. **Consentement avant la création du compte.** L'écran qui précède la connexion dit que Google conserve l'email du compte. Il demande aussi le consentement explicite de l'article 9 (ADR 0003). Supprimer son compte (un tap, N9) supprime le compte en base, ses appareils, puis l'utilisateur Firebase depuis l'app (`user.delete()`, comme dans StageKamp).
7. **Comptes de l'équipe** : connexion Google, avec la validation en deux étapes activée sur le compte Google. Un admin a accès à toutes les annonces. Le rôle reste porté en base (ADR 0003).
8. **Les autres prestataires ne sont pas des exceptions** :
   - **Brevo** (France) est un sous-traitant UE, et ne reçoit jamais de nom de défunt (ADR 0004).
   - **Sentry** est utilisé dans sa région UE, avec le nettoyage des données personnelles activé : ni corps de requête, ni nom, ni email, ni jeton, ni IP.
   - **GitHub** n'héberge que du code et des données fictives (garde de CI).
   - **Cloudflare**, utilisé devant StageKamp, n'est **pas** placé devant Janaza en V1 (ADR 0005).

   Toute nouvelle exception hors UE demande un nouvel ADR.

## Alternatives considérées

- **Authentification maison** : lien de connexion envoyé par Brevo, et vérification du jeton Google pour la connexion Google. Les emails resteraient dans l'UE, mais la connexion Google passe de toute façon par Google. Cela coûterait 1 à 2 jours, et une surface de sécurité de plus à maintenir seul. Écartée pour la V1. La sortie reste possible, puisque `account` est la référence et que l'UID Firebase n'est qu'un identifiant externe (ADR 0003 de StageKamp).
- **Keycloak ou Spring Authorization Server** : un serveur d'identité de plus à exploiter, contraire à N15.
- **Push sans Google** (UnifiedPush, ntfy) : il faut une app de distribution sur le téléphone, ce qu'on ne peut pas demander à une famille en deuil.
- **Pas de push, seulement des emails** : moins de données chez Google, mais une notification par email n'arrive pas de façon fiable en moins de 2 minutes la nuit (N14).

## Conséquences

- **Avantages** :
  - Une authentification fiable et un canal de push unique, déjà intégrés et testés dans StageKamp.
  - Le contenu sensible (défunts, familles, abonnements) reste dans l'UE.
- **Inconvénients** :
  - L'email, l'UID et l'existence même d'un compte Janaza sont chez Google, avec l'inférence religieuse qu'ils permettent. Le registre, la politique de confidentialité en quatre langues et la DPIA doivent le dire explicitement.
  - Pour une connexion Google, Firebase stocke le nom affiché et la photo du compte Google. Janaza ne les lit pas et ne les copie pas en base, mais ils existent chez Google : la politique de confidentialité le dit.
  - On dépend d'un fournisseur. Un changement des conditions de Google, ou une invalidation du DPF, obligerait à activer la sortie décrite plus haut.
