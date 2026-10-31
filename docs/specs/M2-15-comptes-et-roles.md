# M2-15 — Comptes, rôles publisher et admin en base, publisher créé par l'équipe

- **Tâche** : M2-15 (1 DJ au calendrier, **1,5 DJ estimée** : voir la section 10). Agents : `backend-dev`, `tester` (e2e). **Passage `privacy-officer` obligatoire** : compte, personne de référence d'un publisher, code d'invitation (`CLAUDE.md`).
- **Exigences** : D2, E1, N7, N9, N16, ADR 0003 (points 2 « account » et « publisher », 3, 7 et 8), ADR 0007 (points 6 et 7).
- **Dépend de** : rien dans le sprint 3. M2-16 à M2-21 dépendent de cette tâche (table `audit_log`, rôles, refus par défaut).
- **Reprise de StageKamp** (ADR 0001) : paquet `account/` (`AccountRepository.lockOrCreate` et `lock`, `AccountController`, `AccountWebConfiguration`), `V10__create_account.sql` et `V11__account_last_active.sql`, spec `StageKamp/docs/specs/M1-08-auth-follows.md` (création du compte à la première requête authentifiée, aucun identifiant de compte dans les routes `/me`). Les abonnements, les appareils, `PATCH /me` et `DELETE /me` de StageKamp arrivent avec M2-31 et M2-32.
- **Point de revue repris** (revue `tech-lead` du sprint 1) : `SecurityConfiguration` passe en refus par défaut, et l'e2e remplace `expectAuthenticatedNotFound` sur `GET /me` par le résultat exact (200).
- **Revue privacy du 2026-10-31** (`docs/legal/sprint-3-specs-annonces.md`) appliquée :
  - P2 : `toString()` masqués, test au niveau `TRACE` ;
  - P3 : `verification_kind` et `verification_number` à la place du texte libre ;
  - P5 : une seule constante pour les routes internes ;
  - P8 : liste fermée des actions, champs tirés d'une liste par cible ;
  - P14 : exemples manifestement fictifs ;
  - P10 : rectification de la personne de référence renvoyée à M2-27b ;
  - conditions des décisions 5.1 et 5.2 (sections 2.1, 2.2 et 5.3).

## 1. Périmètre

- Table `account`, créée à la première requête authentifiée, comme dans StageKamp.
- Table `publisher` : une personne vérifiée qui publie pour une mosquée ou une pompe funèbre.
- Table `audit_log` (ADR 0003, point 8). Elle est créée ici et non en M2-16, parce que la création et la confirmation d'un publisher sont déjà des actions auditées.
- Rôles lus en base à chaque requête : `account.is_admin`, et les lignes `publisher` actives du compte. Les revendications personnalisées du jeton sont ignorées.
- `GET /api/v1/me`, et le rattachement d'un compte à un publisher par un code d'invitation.
- Endpoints admin des publishers : création, nouveau code, confirmation (`trusted_at`), révocation.
- Commande serveur `AdminCommand` : seul moyen de poser ou retirer `is_admin`.
- `SecurityConfiguration` en refus par défaut.

## 2. Décisions

### 2.1 Rattacher un compte Firebase à un publisher : code d'invitation à usage unique

Le compte ne stocke ni email ni nom (section 2.3). L'équipe ne peut donc pas retrouver un compte par son email. Le lien se fait par un **code d'invitation** :

1. Pendant l'appel ou la visite de vérification (D2), l'admin crée le publisher (`POST /api/v1/admin/publishers`). L'API renvoie un code, **une seule fois**.
2. L'admin lit le code à la personne. Elle se connecte au portail (lien par email ou Google), puis saisit le code (`POST /api/v1/me/invitation`).
3. Le compte est alors rattaché à la ligne `publisher`, et le code est effacé.

Règles du code :
- 12 caractères de l'alphabet de Crockford (`0123456789ABCDEFGHJKMNPQRSTVWXYZ`), tirés d'un `SecureRandom`, soit 60 bits. Affiché `XXXX-XXXX-XXXX`.
- À la saisie : majuscules, tirets et espaces ignorés, `I` et `L` lus `1`, `O` lu `0` (décodage de Crockford). Une personne au téléphone ne confond donc pas deux caractères.
- Seule son empreinte SHA-256 (hex) est stockée (`invitation_code_hash`). Le code n'est jamais journalisé.
- Valable **72 heures**. L'admin peut en créer un nouveau, ce qui annule le précédent.
- Limite de débit : 5 essais par compte et par 15 minutes, 30 essais par minute au total. Avec 60 bits, une recherche exhaustive est exclue.
  - Les seaux sont en mémoire (`TokenBucket`). Le seau par compte est indexé par l'UUID du compte, dans une table bornée comme celle de `ReportRateLimiter`.
  - Ni la clé ni le compte ne sont jamais journalisés.
- Un code ne se renouvelle que sur une ligne **jamais rattachée** (statuts `INVITED` et `INVITATION_EXPIRED`). Une ligne dont le compte a été supprimé n'est pas réutilisée : l'équipe crée un nouveau publisher. Une ligne n'est donc rattachée qu'une fois.

Pendant le même appel, la personne fait l'annonce d'essai avec l'équipe (M2-17, E1), puis l'admin pose `trusted_at`.
- **Condition de la revue privacy** (5.2, point 3) : `trusted_at` ne se pose que si l'annonce d'essai a été faite **par le compte que la personne vient de rattacher**, c'est-à-dire si `test_announcement_at` est postérieur à l'heure de la ligne `PUBLISHER_LINKED` d'`audit_log` (section 5.3). Aucune colonne de plus.
- Si quelqu'un d'autre a utilisé le code, la vraie personne reçoit le 400. L'équipe révoque alors la ligne et recrée le publisher.

### 2.2 Consentement de l'article 9 : pas pour un compte publisher, demandé avant le premier abonnement

- L'ADR 0003 (point 9) demande le consentement explicite parce que suivre une mosquée, ou avoir un compte d'abonné, rend une conviction religieuse probable.
- Un compte publisher ou admin est un **compte professionnel** : la personne agit pour une organisation, sur la base de l'accord de publication conclu à la vérification. Il ne demande pas ce consentement. Le portail affiche la notice d'information du portail (L-01). La DPIA traite l'inférence possible (privacy-officer).
- Le consentement d'un abonné est demandé dans l'app **avant la connexion** (ADR 0007, point 6, inchangé). L'app l'enregistre par son premier appel authentifié. Le serveur l'exige avant toute donnée qui révèle l'inférence : abonnements et appareils (M2-31, M2-32). Les colonnes `consent_version` et `consented_at` arrivent donc avec M2-31.
- Un publisher qui veut aussi s'abonner avec le même compte donne ce consentement à ce moment-là, sans exception pour les publishers (M2-31, M2-32).

**Décision par défaut du lead (2026-10-31), que le fondateur peut changer** : le portail reste **sans case de consentement de l'article 9** jusqu'à l'avis de l'avocat (question A de la revue privacy : base de l'article 9.2.e, ou information suffisante). D'ici là, les comptes de tous les environnements sont fictifs (règle de `CLAUDE.md`, déjà en place).

**Conditions de la revue privacy** (section 5.1) :
1. **Notice d'information dans le portail, avant la saisie du code** (M2-24, texte validé en L-01). Ce n'est pas une case de consentement. Brouillon FR de la revue, section 5.1 : « Ce portail sert à publier les annonces de janaza de votre organisation. Nous enregistrons votre nom et votre téléphone de personne de référence, le lien entre votre compte et l'organisation, et les actions faites en son nom (journal gardé 12 mois). Votre adresse email et votre connexion sont gérées par Google (Firebase), aux États-Unis. Publier pour une mosquée peut laisser deviner une conviction religieuse : ces données servent uniquement au portail, nous ne les transmettons à personne, et votre nom et votre téléphone sont effacés quand votre accès prend fin. Pour les corriger ou les effacer : [adresse vie privée]. » NL à écrire avec le texte final, puis à faire relire ; AR et TR à traduire.
2. **Comptes sans rôle** (M2-31) : M2-31 enregistre le consentement d'abonné dans la requête qui crée un compte d'abonné, **ou** supprime après 24 heures tout compte sans rôle ni consentement, comme les orphelins Firebase.
3. **Rien chez Google** : aucune revendication personnalisée, jamais (ni rôle, ni organisation) ; ADR 0007, point 4.
4. Registre (ligne T5) et DPIA (L-01).

### 2.3 Colonnes du compte dans cette tâche

`account` ne reçoit que ce qui sert dès maintenant : `firebase_uid`, `language`, `is_admin`, `last_active_on`, `created_at`, `updated_at`. Les autres colonnes de l'ADR 0003 arrivent avec leur premier usage :
- `email` (copié de la revendication `email` vérifiée, pour un publisher ou un admin) : M2-33, premier envoi d'email. Aucun email n'est stocké avant d'être utile (minimisation) ;
- `quiet_start`, `quiet_end`, `email_fallback`, `consent_version`, `consented_at`, `inactivity_warned_at` : M2-31.

### 2.4 Rôle admin : une commande serveur

`is_admin` ne se pose que par `AdminCommand` (section 6), lancée sur le serveur, jamais par l'API (ADR 0003, point 3). Même principe que `validateContent` : une fonction `main` en Kotlin, testée, avec des codes de sortie. Elle n'utilise pas le contexte Spring.

## 3. Migration `V9__create_account_publisher_and_audit_log.sql`

Numérotation : `V8` est pris par la migration des communes (`docs/specs/sprint-3-schema-et-export.md`), qui peut être livrée en parallèle. Les numéros suivent l'ordre de fusion. Si l'ordre change, le lead renumérote avant la fusion : aucune base partagée n'a encore ces migrations.

```sql
-- Accounts (ADR 0003, point 2), ported from StageKamp V10 and V11 (ADR 0001): created on the first authenticated
-- request, keyed by the Firebase UID. No name and, in this version, no e-mail address: the e-mail of a publisher or an
-- admin arrives with its first use (M2-33), the subscriber settings and the article 9 consent with the subscriptions
-- (M2-31). The row is deleted, not purged (ADR 0003, point 7, exception R23).
CREATE TABLE account (
    id             uuid PRIMARY KEY DEFAULT uuidv7(),
    firebase_uid   text NOT NULL UNIQUE CHECK (char_length(firebase_uid) BETWEEN 1 AND 128),
    -- Language of the portal and, later, of the notifications and e-mails.
    language       text NOT NULL DEFAULT 'FR' CHECK (language IN ('FR', 'NL', 'AR', 'TR')),
    -- The team (ADR 0003, point 3): set by the server command only (AdminCommand), never by the API.
    is_admin       boolean NOT NULL DEFAULT false,
    -- Last day (Europe/Brussels) of an authenticated request, written at most once a day (StageKamp V11).
    last_active_on date NOT NULL,
    -- Written by the API with the injected clock, like every instant of the announcement flow (driven clock in e2e).
    created_at     timestamptz NOT NULL,
    updated_at     timestamptz NOT NULL
);

-- The admin who verified a mosque or a funeral home (E2): announced by V3, now that account exists.
ALTER TABLE organization
    ADD CONSTRAINT organization_verified_by_fkey FOREIGN KEY (verified_by) REFERENCES account (id) ON DELETE SET NULL;

-- A verified person who publishes for a mosque or a funeral home (D2, E1, N7; ADR 0003, points 2 and 3). One row per
-- person and organization. The reference person's name and phone are the only personal data: set to NULL with
-- purged_at at the revocation, at the end of the verification (expires_at), when the account is deleted, or 30 days
-- after an invitation that was never redeemed (M2-20). The pseudonymous row is deleted 12 months after purged_at (M2-20).
CREATE TABLE publisher (
    id                     uuid PRIMARY KEY DEFAULT uuidv7(),
    organization_id        uuid NOT NULL,
    organization_type      text NOT NULL CHECK (organization_type IN ('MOSQUE', 'FUNERAL_HOME')),
    -- Linked when the person redeems the invitation code; NULL before, and after the deletion of the account.
    account_id             uuid REFERENCES account (id) ON DELETE SET NULL,
    reference_name         text CHECK (btrim(reference_name) = reference_name AND char_length(reference_name) BETWEEN 2 AND 100),
    -- E.164, as the phones of the directory.
    reference_phone        text CHECK (reference_phone ~ '^\+[1-9][0-9]{7,14}$'),
    verification_method    text NOT NULL CHECK (verification_method IN ('PHONE_CALL', 'DOCUMENT', 'IN_PERSON')),
    -- The organization's public reference, never an identity document (R19): its enterprise number at the BCE (KBO) or
    -- the numac of its publication in the Moniteur belge, 10 digits in both cases (the API strips dots, spaces and a
    -- leading "BE"). No letter can enter, hence no name, nor a national register number (11 digits).
    verification_kind      text NOT NULL CHECK (verification_kind IN ('BCE', 'MONITEUR')),
    verification_number    text NOT NULL CHECK (verification_number ~ '^[0-9]{10}$'),
    verified_at            timestamptz NOT NULL,
    verified_by            uuid REFERENCES account (id) ON DELETE SET NULL,
    -- SHA-256 (hex) of the one-time invitation code read to the person during the verification call; the code itself
    -- is never stored nor logged. Cleared when redeemed.
    invitation_code_hash   text UNIQUE CHECK (invitation_code_hash ~ '^[0-9a-f]{64}$'),
    invitation_expires_at  timestamptz,
    -- E1: the test announcement made with the team (test mode writes no announcement), then the team's confirmation.
    test_announcement_at   timestamptz,
    trusted_at             timestamptz,
    -- verified_at + 12 months, written by the API (a timestamptz + interval is not immutable, so not generated).
    expires_at             timestamptz NOT NULL,
    revoked_at             timestamptz,
    purged_at              timestamptz,
    created_at             timestamptz NOT NULL,
    CONSTRAINT publisher_organization_fkey FOREIGN KEY (organization_id, organization_type) REFERENCES organization (id, type),
    CONSTRAINT publisher_account_once_per_organization UNIQUE (organization_id, account_id),
    CONSTRAINT publisher_trusted_after_test CHECK (trusted_at IS NULL OR test_announcement_at IS NOT NULL),
    CONSTRAINT publisher_invitation_pair CHECK ((invitation_code_hash IS NULL) = (invitation_expires_at IS NULL)),
    CONSTRAINT publisher_invitation_not_linked CHECK (invitation_code_hash IS NULL OR account_id IS NULL),
    CONSTRAINT publisher_expires_after_verification CHECK (expires_at > verified_at),
    CONSTRAINT publisher_reference_until_purge CHECK (
        CASE WHEN purged_at IS NULL THEN reference_name IS NOT NULL AND reference_phone IS NOT NULL
             ELSE num_nulls(reference_name, reference_phone, invitation_code_hash) = 3 END)
);

CREATE INDEX publisher_account_id_idx ON publisher (account_id);

-- Audit trail (E3; ADR 0003, point 8): who did what to which target, and the NAMES of the fields changed, never their
-- values. Never a deceased's name, an e-mail, a token, a comment or an IP address. Append-only; deleted after 12 months
-- by the hourly job (M2-20).
CREATE TABLE audit_log (
    id             uuid PRIMARY KEY DEFAULT uuidv7(),
    occurred_at    timestamptz NOT NULL,
    actor_kind     text NOT NULL CHECK (actor_kind IN ('ACCOUNT', 'PUBLISHER', 'RELATIVE_LINK', 'PUBLIC_REPORT', 'SYSTEM')),
    -- No foreign key: the actor may be deleted. ACCOUNT: account id (the team). PUBLISHER: publisher id, which survives
    -- the deletion of the account. PUBLIC_REPORT: report id. RELATIVE_LINK and SYSTEM: none.
    actor_id       uuid,
    -- A closed list (privacy review P8): the actions of ADR 0003, point 8, through M2-21. A task that adds an action adds
    -- it here by a migration, and to the Kotlin enumeration AuditAction, the only way the code writes one.
    action         text NOT NULL CHECK (action IN (
        'PUBLISHER_CREATED', 'PUBLISHER_INVITATION_RENEWED', 'PUBLISHER_LINKED', 'PUBLISHER_TEST_ANNOUNCEMENT',
        'PUBLISHER_TRUSTED', 'PUBLISHER_REVOKED', 'PUBLISHER_PURGED', 'PUBLISHER_DELETED', 'ADMIN_GRANTED', 'ADMIN_REVOKED',
        'ANNOUNCEMENT_PUBLISHED', 'ANNOUNCEMENT_CORRECTED', 'ANNOUNCEMENT_POSTPONED', 'ANNOUNCEMENT_REVIEWED',
        'ANNOUNCEMENT_ANONYMISED', 'ANNOUNCEMENT_WITHDRAWN', 'ANNOUNCEMENT_EXPIRED', 'ANNOUNCEMENT_DELETED',
        'WITHDRAWAL_LINK_REGENERATED', 'REPORT_DECIDED', 'REPORT_COMMENT_ERASED')),
    target_kind    text NOT NULL CHECK (target_kind IN ('ACCOUNT', 'PUBLISHER', 'ANNOUNCEMENT', 'REPORT', 'ORGANIZATION')),
    target_id      uuid NOT NULL,
    -- Column names of the target's table, from a Kotlin allow-list per target (AuditField); this pattern is the net.
    changed_fields text[] NOT NULL DEFAULT '{}' CHECK (text_array_matches(changed_fields, '^[a-z][a-z_]{0,62}$')),
    CONSTRAINT audit_log_actor_id CHECK ((actor_kind IN ('ACCOUNT', 'PUBLISHER', 'PUBLIC_REPORT')) = (actor_id IS NOT NULL))
);

CREATE INDEX audit_log_target_idx ON audit_log (target_kind, target_id);
CREATE INDEX audit_log_occurred_at_idx ON audit_log (occurred_at);

-- Append-only (ADR 0003, point 8): no UPDATE, and no DELETE of a row younger than 12 months by the database's clock.
-- The messages carry no value.
CREATE FUNCTION audit_log_append_only() RETURNS trigger
    LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP = 'UPDATE' THEN
        RAISE EXCEPTION 'audit_log is append-only' USING ERRCODE = 'restrict_violation';
    END IF;
    IF OLD.occurred_at > now() - interval '12 months' THEN
        RAISE EXCEPTION 'audit_log rows are kept 12 months' USING ERRCODE = 'restrict_violation';
    END IF;
    RETURN OLD;
END
$$;

CREATE TRIGGER audit_log_append_only BEFORE UPDATE OR DELETE ON audit_log
    FOR EACH ROW EXECUTE FUNCTION audit_log_append_only();
```

**Vérifié le 2026-10-31** avec Podman sur `docker.io/postgis/postgis:18-3.6` (PostgreSQL 18.6, locale `en_US.utf8`), après V1 à V7 et V8 : chaque contrainte refuse sa ligne :
- publisher d'une commune (`publisher_organization_type_check`) ;
- type qui ne correspond pas à l'organisation (`publisher_organization_fkey`) ;
- code sur une ligne déjà rattachée (`publisher_invitation_not_linked`) ;
- empreinte sans échéance (`publisher_invitation_pair`) ;
- `trusted_at` sans annonce d'essai (`publisher_trusted_after_test`) ;
- même compte deux fois pour une organisation (`publisher_account_once_per_organization`), alors qu'un même compte pour une autre organisation passe ;
- purge qui garde le nom, ou nom absent avant la purge (`publisher_reference_until_purge`) ;
- téléphone hors E.164 ;
- `expires_at = verified_at`.

Le même jour :
- la suppression d'un compte met `publisher.account_id` à `NULL` ;
- `audit_log` refuse un `UPDATE` et le `DELETE` d'une ligne récente, accepte celui d'une ligne de plus de 12 mois ;
- `audit_log` refuse un nom de champ qui ressemble à une valeur (`{"Fictif Exemple"}`) et un acteur incohérent.

**Second passage, après la revue privacy (2026-10-31, même image)** :
- `verification_number` accepte `0123456789` (`BCE`) et `2019012345` (`MONITEUR`) ;
- il refuse `0123.456.789` (la normalisation est faite par l'API), 11 chiffres (forme d'un numéro de registre national) et « Fictif Nom » ;
- `verification_kind` refuse une autre valeur ;
- la liste fermée d'`action` (contrainte nommée `audit_log_action_check` par PostgreSQL) refuse `FICTIF_EXEMPLE`, une valeur écrite en capitales qui respectait l'ancien motif, et accepte les 21 actions de la liste.

Le texte SQL ci-dessus est celui de la migration écrite par backend-dev ; il ne diffère de la vérification que par les commentaires.

Remarques :
- `created_at` sans `DEFAULT now()`, contrairement à StageKamp : l'API l'écrit avec l'horloge injectée, que l'e2e pilote (spec M2-20, section 8).
- Le déclencheur de `audit_log` compare à l'horloge de la base (`now()`). En production, c'est la même que celle de l'API. Le job de M2-20 borne donc sa suppression par les deux horloges.
- `audit_log` n'a ni `expires_at` ni `purged_at` : il ne contient aucun nom. Sa ligne est supprimée après 12 mois.
- La liste des actions est fermée. V9 porte **toutes celles du sprint 3** (M2-15 à M2-21), connues dès maintenant. Une tâche ultérieure qui en ajoute une remplace la contrainte (`DROP CONSTRAINT audit_log_action_check`, puis `ADD CONSTRAINT`) et complète `AuditAction`.

## 4. Sécurité : refus par défaut, rôles lus en base

### 4.1 Routes

| Routes | Accès | Jeton lu ? |
| --- | --- | --- |
| `/api/v1/checklists/**`, `/api/v1/organizations/**`, `/api/v1/cemeteries/**`, `/api/v1/communes/**` | public (toute méthode : le contrôleur répond 405 si besoin) | non |
| `/api/v1/reports` | public | non (signalement anonyme, M2-14) |
| `/api/v1/announcements` (flux public, M2-21) | public | non |
| `/api/v1/internal/**` (M2-19, M2-21) | public pour Spring Security, gardé par le filtre du jeton interne (spec M2-18-M2-19, section 7.1) | non |
| `/v3/api-docs`, `/v3/api-docs/**`, `/swagger-ui.html`, `/swagger-ui/**`, `/actuator/health`, `/actuator/health/**`, `/error` | public | non |
| `/api/v1/admin/**` | authentifié **et** `account.is_admin` lu en base | oui |
| `/api/v1/publisher/**` | authentifié **et** au moins une ligne `publisher` active lue en base | oui |
| **toute autre route**, `/api/v1/me/**` et les routes inconnues comprises | authentifié | oui |

- La liste publique est une constante unique (`PUBLIC_PATHS`), utilisée par la chaîne de filtres et par le résolveur de jeton.
- **Routes internes (P5)** : une constante `INTERNAL_PATHS` (`PathPatternRequestMatcher` sur `/api/v1/internal/**`), incluse dans `PUBLIC_PATHS`. La règle `permitAll` l'utilise ici. `InternalRouteFilter` (M2-19, section 7.1) utilisera **la même constante**, placé dans la chaîne de sécurité, avant l'autorisation. Le filtre et la règle ne peuvent donc pas comprendre un chemin différemment.
- `AccountBearerTokenResolver` lit l'en-tête `Authorization` sur toute route **hors** `PUBLIC_PATHS`, et seulement l'en-tête (pas la requête, pas le corps). Les routes publiques ignorent le jeton : un jeton expiré ne casse pas une lecture, et un signalement reste anonyme.
- Une route inconnue sans jeton répond désormais 401 (au lieu de 404). Avec un jeton valide, elle répond 404 `/problems/not-found` comme aujourd'hui. Une route inconnue sous un préfixe public (`/api/v1/organizations/x/y`) reste 404 sans jeton.
- `/api/v1/admin/**` : un `AuthorizationManager` lit `SELECT is_admin FROM account WHERE firebase_uid = :uid`. Pas de compte, ou `false` : 403. Il ne crée pas de compte.
- `/api/v1/publisher/**` : un `AuthorizationManager` vérifie qu'il existe une ligne publisher **active** du compte (section 4.2). Sinon : 403. La vérification par organisation se fait ensuite dans le service (section 4.3).
- Un droit retiré en base prend effet à la requête suivante (ADR 0003, point 3).
- `Cache-Control: no-store` (le `CacheControlHeadersWriter` de Spring) sur toute route hors `PUBLIC_PATHS`, et aussi sur `/api/v1/announcements` et `/api/v1/internal/**` (spec M2-21, section 6). Les routes de contenu gardent leur `ETag` et `no-cache`.
- Le refus du pare-feu (`requestRejectedHandler`) garde ces en-têtes, comme aujourd'hui.

### 4.2 Publisher actif

```sql
SELECT p.id, p.organization_id, p.organization_type, o.name, p.trusted_at, p.test_announcement_at, p.expires_at
FROM publisher p
JOIN account a ON a.id = p.account_id
JOIN organization o ON o.id = p.organization_id AND o.withdrawn_at IS NULL
WHERE a.firebase_uid = :uid
  AND p.revoked_at IS NULL AND p.purged_at IS NULL AND :now < p.expires_at
```

- `:now` est l'instant de l'horloge injectée. Aucune requête du paquet n'utilise `now()` de la base.
- Un publisher actif accède au portail. Il ne publie une vraie annonce que si `trusted_at` est posé (M2-17).

### 4.3 Erreurs d'accès

| Cas | Statut | `type` |
| --- | --- | --- |
| Pas de jeton, jeton invalide | 401 | `/problems/unauthenticated` (inchangé), avec `WWW-Authenticate: Bearer` |
| Clés de Firebase indisponibles | 503 | `/problems/service-unavailable` (inchangé) |
| Route admin sans `is_admin`, route publisher sans ligne active | 403 | **nouveau** `/problems/forbidden`, titre « Forbidden », détail fixe « Your account does not have access to this resource » |
| Ressource d'une autre organisation (annonce, notification) | 404 | `/problems/not-found` : on ne révèle pas qu'elle existe |
| Action impossible dans l'état de la ressource (section 5) | 409 | **nouveau** `/problems/conflict`, détail fixe par cas |

`ApiExceptionHandler` reçoit `ForbiddenException` et `ConflictException`. L'`AccessDeniedHandler` de la chaîne répond le même problème 403.

## 5. Endpoints

Conventions de StageKamp (`M1-07-api.md`) : JSON en camelCase, types stricts, propriétés inconnues refusées, erreurs RFC 9457 regroupées dans un seul 400. Corps limités à **4 096 octets** sur `/api/v1/me/**`, `/api/v1/publisher/**` et `/api/v1/admin/**` (`RequestBodyLimitFilter`, après Spring Security). Aucune réponse ne recopie une valeur reçue.

### 5.1 `GET /api/v1/me`

Crée le compte à la première requête (`lockOrCreate`, avec l'horloge injectée), et met `last_active_on` à jour une fois par jour.

**200** :

```json
{
  "id": "0192f0c4-7d1e-7c3a-9b2e-5a1f3c4d5e6f",
  "language": "FR",
  "isAdmin": false,
  "publishers": [
    {
      "id": "0192f0c4-8a00-7c3a-9b2e-5a1f3c4d5e70",
      "organization": { "id": "0192f0c4-…", "type": "MOSQUE", "name": "Mosquée Fictif Exemple" },
      "referenceName": "Fictif Référent",
      "referencePhone": "+32000000001",
      "testAnnouncementAt": "2026-12-01T10:12:00Z",
      "trustedAt": "2026-12-01T10:20:00Z",
      "expiresAt": "2027-12-01T10:00:00Z"
    }
  ],
  "createdAt": "2026-12-01T09:58:00Z",
  "lastActiveOn": "2026-12-01"
}
```

- `publishers` : les lignes actives seulement (section 4.2), par nom d'organisation. C'est aussi l'export des données de la personne : son nom et son téléphone de référence lui sont montrés, à elle seule.
- Ni UID Firebase, ni email.

### 5.2 `POST /api/v1/me/invitation` — utiliser un code d'invitation

**Corps** : `{ "code": "UUUU-UUUU-UUUU" }`. Exemple volontairement invalide : `U` n'est pas dans l'alphabet de Crockford (P14).

Dans une transaction :
1. normaliser le code (section 2.1) ;
2. chercher, en verrouillant la ligne, le publisher dont `invitation_code_hash` vaut l'empreinte, avec `:now < invitation_expires_at`, `account_id IS NULL`, `revoked_at IS NULL`, `purged_at IS NULL`, `:now < expires_at`, et une organisation non retirée ;
3. poser `account_id`, effacer `invitation_code_hash` et `invitation_expires_at` ;
4. écrire `audit_log` : `PUBLISHER_LINKED`, acteur `ACCOUNT` (le compte), cible `PUBLISHER`, champs `{account_id}`.

**200** : le corps de `GET /api/v1/me`, avec le nouveau publisher.

| Cas | Statut | `type` | `errors` |
| --- | --- | --- | --- |
| Code absent, mal formé, inconnu, expiré, déjà utilisé, publisher révoqué ou échu | 400 | `/problems/invalid-parameter` | `code` : « invalid or expired invitation code » (même message dans tous les cas) |
| Le compte est déjà publisher de cette organisation | 409 | `/problems/conflict` | — (« this account already publishes for this organization ») |
| Propriété inconnue, JSON mal formé | 400 | `/problems/invalid-parameter` | comme M2-14 |
| Trop d'essais | 429 | `/problems/too-many-requests` | `Retry-After` |

Le code n'apparaît ni dans les journaux, ni dans une réponse, ni dans `toString()` du corps (`<redacted>`).

### 5.3 Publishers, côté admin (`/api/v1/admin/publishers`)

Toutes ces routes exigent `is_admin` (section 4.1). Chaque action écrit `audit_log` avec l'acteur `ACCOUNT` (l'admin).

**`POST /api/v1/admin/publishers`** — après la vérification manuelle (D2) :

```json
{
  "organizationId": "0192f0c4-…",
  "referenceName": "Fictif Référent",
  "referencePhone": "+32000000001",
  "verificationMethod": "PHONE_CALL",
  "verificationKind": "BCE",
  "verificationNumber": "0000000000"
}
```

| Champ | Règle |
| --- | --- |
| `organizationId` | organisation de type `MOSQUE` ou `FUNERAL_HOME`, non retirée → sinon 400 « unknown organization » |
| `referenceName` | 2 à 100 caractères une fois nettoyé, sans caractère de contrôle. La personne de référence (N7), jamais affichée publiquement |
| `referencePhone` | E.164 (`^\+[1-9][0-9]{7,14}$`), espaces et points retirés avant contrôle |
| `verificationMethod` | `PHONE_CALL`, `DOCUMENT`, `IN_PERSON` |
| `verificationKind` | `BCE` (numéro d'entreprise à la Banque-Carrefour des Entreprises) ou `MONITEUR` (numac de la publication au Moniteur belge) |
| `verificationNumber` | 10 chiffres. L'API retire les points, les espaces et un `BE` initial (`BE 0123.456.789` → `0123456789`), puis contrôle `^[0-9]{10}$`. Sinon : 400 `verificationNumber` : « must be a 10-digit BCE number or Moniteur belge numac », **sans recopier la valeur**. **Jamais une pièce d'identité** (R19 ; description OpenAPI) |

L'API pose `verified_at = created_at = :now`, `verified_by` = l'admin, `expires_at = :now + 12 mois`, et un code d'invitation valable 72 heures. Audit : `PUBLISHER_CREATED`.

**201** :

```json
{
  "publisher": { "…": "AdminPublisherView, ci-dessous" },
  "invitationCode": "UUUU-UUUU-UUUU",
  "invitationExpiresAt": "2026-12-04T10:00:00Z"
}
```

`AdminPublisherView` : `id`, `organization` (`id`, `type`, `name`), `status`, `linked` (booléen), `referenceName`, `referencePhone` (`null` une fois purgés), `verificationMethod`, `verificationKind`, `verificationNumber`, `verifiedAt`, `verifiedBy`, `invitationExpiresAt`, `testAnnouncementAt`, `trustedAt`, `expiresAt`, `revokedAt`, `purgedAt`, `createdAt`. Jamais l'empreinte du code ni l'identifiant du compte rattaché.

`status` est calculé : `INVITED` (code en attente), `INVITATION_EXPIRED`, `ACTIVE` (rattaché, sans `trusted_at`), `TRUSTED`, `REVOKED`, `VERIFICATION_EXPIRED`, `UNLINKED` (compte supprimé), `PURGED`.

**`GET /api/v1/admin/publishers?organizationId=&limit=&cursor=`** : par `created_at` décroissant puis `id`, pagination par curseur (`limit` 1 à 100, défaut 50). **`GET /api/v1/admin/publishers/{id}`** : la vue seule, 404 si inconnu.

**`POST /api/v1/admin/publishers/{id}/invitation`** : nouveau code, qui annule le précédent. 201 avec `invitationCode` et `invitationExpiresAt`. Seulement sur une ligne jamais rattachée (`account_id IS NULL AND invitation_code_hash IS NOT NULL`, section 2.1). Sinon 409 : rattachée, rattachée puis compte supprimé, révoquée, échue ou purgée. Audit : `PUBLISHER_INVITATION_RENEWED`.

**`POST /api/v1/admin/publishers/{id}/trust`** : pose `trusted_at = :now`. 200 avec la vue. Audit : `PUBLISHER_TRUSTED`. Cas :

| Cas | Statut | Détail |
| --- | --- | --- |
| Pas d'annonce d'essai (`test_announcement_at` nul), ou essai antérieur à la ligne `PUBLISHER_LINKED` la plus récente de ce publisher dans `audit_log` | 409 `/problems/conflict` | « the test announcement has not been made by the linked account » |
| Non rattaché, révoqué, échu ou purgé | 409 | « the publisher is not active » |
| Déjà confirmé | 200, rien ne change (idempotent) | |

**`POST /api/v1/admin/publishers/{id}/revocation`** : dans une transaction, `revoked_at = :now`, puis la purge immédiate de la personne de référence et du code (`reference_name`, `reference_phone`, `invitation_code_hash`, `invitation_expires_at` à `NULL`, `purged_at = :now`). 200 avec la vue. Audits : `PUBLISHER_REVOKED`, `PUBLISHER_PURGED`. Idempotent sur une ligne déjà révoquée.

Une révocation ne retire pas les annonces publiées : l'équipe les retire une à une si besoin (M2-18).

Le renouvellement après 12 mois (nouvelle vérification) n'est pas dans cette tâche (section 9).

**Masquage (P2)** : `toString()` rend `<redacted>` pour `referenceName`, `referencePhone` et le code d'invitation, sur **toute** classe qui les porte : le corps de création, la ligne lue en base, `AdminPublisherView`, la vue publisher de `GET /me`, les réponses qui portent `invitationCode` et le corps de `POST /me/invitation`.

**Exemples OpenAPI (P14)** : `/v3/api-docs` est public, aussi en production. Les exemples sont donc manifestement faux :
- noms `Fictif …` ;
- téléphones `+32000000001` (aucun numéro belge ne commence par 0 après l'indicatif) ;
- numéro de vérification `0000000000` ;
- code `UUUU-UUUU-UUUU`, hors alphabet.

## 6. Commande `AdminCommand`

```text
./gradlew adminCommand --args="grant <account-id>"     # local, contre la base de infra/
./gradlew adminCommand --args="revoke <account-id>"
./gradlew adminCommand --args="list"
```

Sur le serveur, dans le conteneur du backend (M2-37 en fera un script `infra/admin.sh`) :

```text
java -Dloader.main=be.mazipro.janaza.account.AdminCommandKt org.springframework.boot.loader.launch.PropertiesLauncher grant <account-id>
```

backend-dev vérifie ce lancement dans l'image extraite. À défaut, il utilise `java -cp 'BOOT-INF/classes:BOOT-INF/lib/*' be.mazipro.janaza.account.AdminCommandKt`, et l'écrit dans la spec.

- Connexion JDBC simple, avec les variables de l'environnement du backend (`POSTGRES_HOST`, `POSTGRES_PORT`, `POSTGRES_DB`, `POSTGRES_USER`, `POSTGRES_PASSWORD`) et `logServerErrorDetail=false`. Pas de contexte Spring : la commande ne lance ni l'import ni le job.
- `grant` : `is_admin = true`, `updated_at = now`, audit `ADMIN_GRANTED` (acteur `SYSTEM`, cible `ACCOUNT`, champs `{is_admin}`), dans une transaction. `revoke` : l'inverse, audit `ADMIN_REVOKED`.
- `list` : une ligne par admin, avec l'identifiant, `created_at` et `last_active_on`. Ni UID, ni email.
- Codes de sortie : 0 fait, 1 compte inconnu ou déjà dans cet état, 2 mauvais usage (argument inconnu, identifiant mal formé, variable manquante).
- Procédure pour le fondateur : se connecter une fois au portail (ou à `GET /me` avec un outil local), lire son `id` dans la réponse de `GET /me`, puis lancer `grant` sur le serveur.

## 7. Journal d'audit : composant unique

- Un seul composant (`AuditLog.record(actor, action, target, changedFields)`) écrit dans `audit_log`, dans la transaction de l'action. Les autres paquets ne font jamais d'`INSERT` direct.
- `actor` est un type fermé : `Account(id)`, `Publisher(id)`, `RelativeLink`, `PublicReport(reportId)`, `System`.
- `action` : l'énumération Kotlin `AuditAction`, **miroir exact** de la contrainte `audit_log_action_check`. Un test lit la liste de la contrainte dans `pg_constraint` et la compare à l'énumération.
- `changedFields` : uniquement des valeurs de `AuditField`, une **liste fermée par sorte de cible** (`ACCOUNT` : `is_admin` ; `PUBLISHER` : ses colonnes ; `ANNOUNCEMENT` et `REPORT` : en M2-16). `record` refuse un champ qui n'est pas dans la liste de la cible. Un test vérifie que chaque nom de la liste est une vraie colonne de la table visée (`information_schema.columns`). Le motif de la base reste le filet (P8).
- Actions écrites par cette tâche : `PUBLISHER_CREATED`, `PUBLISHER_INVITATION_RENEWED`, `PUBLISHER_LINKED`, `PUBLISHER_TRUSTED`, `PUBLISHER_REVOKED`, `PUBLISHER_PURGED`, `ADMIN_GRANTED`, `ADMIN_REVOKED`. La contrainte et l'énumération portent déjà celles de M2-16 à M2-21.

## 8. Tests (tester vérifie)

**Backend** (`backend/src/test/kotlin/be/mazipro/janaza/account/` et `security/`, Testcontainers, horloge fixe ; noms `Fictif …`) :
- `D2 creates the account on the first authenticated request and marks it active once a day` (repris de StageKamp).
- `GET /me` : `isAdmin` lu en base ; `publishers` ne liste que les lignes actives (révoquée, échue, purgée, organisation retirée exclues) ; aucune propriété `firebaseUid` ni `email`.
- **Rôles lus en base** : un jeton qui porte une revendication `admin: true` ou `role: "ADMIN"` n'ouvre pas `/api/v1/admin/**` (403). `is_admin` passé à `false` en base : la requête suivante répond 403 avec le même jeton. Même chose pour une révocation de publisher sur `/api/v1/publisher/**`.
- **Refus par défaut** : tableau paramétré des routes de la section 4.1. Sans jeton, `/api/v1/me`, `/api/v1/admin/publishers`, `/api/v1/publisher/announcements` et `/api/v1/inconnue` répondent 401 ; les routes publiques répondent sans 401, avec un en-tête `Authorization` invalide compris (un signalement reste possible). Avec un jeton valide, `/api/v1/inconnue` répond 404.
- **Variantes de chemin (P5)** : `INTERNAL_PATHS` reconnaît `/api/v1/internal`, `/api/v1/internal/` et `/api/v1/internal/x` (avec `PathPattern`, `/**` couvre aussi zéro segment), et ne reconnaît pas `/api/v1/internalx`. `/api/v1//internal/x`, `/api/v1/%69nternal/x` et `/api/v1/internal;x=1/x` sont refusés par le pare-feu (400). Les cas avec et sans l'en-tête interne sont ajoutés par M2-19.
- `Cache-Control` contient `no-store` sur `/api/v1/me` et sur un 401, un 403, un 404 authentifié.
- **Invitation** : code accepté avec tirets, espaces, minuscules, `O`/`0` et `I`/`1` échangés ; refusé après 72 h (horloge + 72 h), après utilisation, sur un publisher révoqué : même 400 dans tous les cas. Deuxième rattachement du même compte à la même organisation : 409. 6e essai en 15 minutes : 429 avec `Retry-After`. La table du seau par compte reste bornée après 10 001 comptes différents.
- **Admin publishers** :
  - chaque règle de la section 5.3 ;
  - `trust` sans annonce d'essai → 409, et avec un essai antérieur au `PUBLISHER_LINKED` le plus récent → 409 (ligne d'audit insérée en SQL avant l'essai) ;
  - nouveau code refusé (409) sur une ligne rattachée, et sur une ligne dont le compte a été supprimé ;
  - révocation → `reference_name` et `reference_phone` nuls, `purged_at` posé, deux lignes d'audit ;
  - `AdminPublisherView` sans empreinte ni identifiant de compte.
- **Numéro de vérification** : `BE 0123.456.789`, `0123 456 789` et `0123456789` donnent `0123456789` ; `Fictif Nom`, 9 et 11 chiffres → 400 sur `verificationNumber`, dont le corps ne contient pas la valeur envoyée.
- **Journaux au niveau `TRACE` racine (P2)**, sur le parcours complet création → nouveau code → rattachement → confirmation → révocation :
  - avec le nom marqué `Fictif Référent-Secret` et le téléphone `+32000000009` ;
  - ni ce nom, ni ce téléphone, ni aucun code d'invitation n'apparaissent dans un journal capturé (comme `ReportLogsTests`) ;
  - même contrôle sur un 400 de création et sur un 400 de rattachement.
- **Données de test** : téléphones `+3200…`, noms `Fictif …`. devops ajoute le motif `+3200` à l'étape des journaux d'`e2e.yml`.
- **Audit** :
  - chaque action de la section 7 écrit une ligne, avec l'acteur et des noms de champs seulement ;
  - un test lit toute la table après le scénario et vérifie qu'aucune valeur `Fictif` n'y figure ;
  - `AuditAction` est égale à la liste de `audit_log_action_check` ;
  - chaque `AuditField` existe dans la table de sa cible ;
  - `record` refuse un champ hors de la liste de la cible.
- **Commande** : `grant`, `revoke`, `list` contre Testcontainers ; codes de sortie 0, 1, 2 ; une ligne d'audit `ADMIN_GRANTED`.
- **Migration** : `PublisherTableTests` et `AuditLogTableTests` reprennent les cas vérifiés à la section 3 (une contrainte par test).

**`OpenApiDocumentTests`** :
- `lists every api v1 endpoint` : ajouter les routes de la section 5.
- Les routes `/me`, `/publisher` et `/admin` portent l'exigence `bearerAuth` et documentent 401, 403 (sauf `/me`), 503 en `application/problem+json`.
- `POST /api/v1/admin/publishers` : la description de `verificationNumber` contient « never an identity document ».
- **Exemples (P14)** : les exemples de `referenceName` commencent par « Fictif », ceux de `referencePhone` par `+3200`, celui de `verificationNumber` vaut `0000000000` et celui de `invitationCode` vaut `UUUU-UUUU-UUUU`.

**e2e** (`e2e/tests/api/me.spec.ts`, `admin-publishers.spec.ts`) :
- `auth.spec.ts` : `GET /api/v1/me` avec un jeton valide → **200** et le compte (remplace `expectAuthenticatedNotFound`). `expectAuthenticatedNotFound` ne sert plus qu'aux routes inconnues sous `/api/v1/me/`.
- Un utilisateur `e2e-admin-<run>` devient admin par SQL dans les fixtures (données de test seulement, `e2e/support/db.ts`). Il crée un publisher pour une mosquée `E2E …`, lit le code ; un utilisateur `e2e-publisher-<run>` l'utilise → `GET /me` montre la mosquée. Le même code une seconde fois → 400.
- Le nettoyage supprime les publishers des organisations `E2E %` avant ces organisations ; les lignes d'`audit_log` de moins de 12 mois restent (sans nom, refus du déclencheur).

## 9. Hors périmètre

- Création et modification des fiches de mosquées et de pompes funèbres (back-office) : **M2-27b**, « API admin des fiches mosquées et pompes funèbres », tâche du sprint 4 ajoutée par le fondateur le 2026-10-31.
- **Rectification de la personne de référence (P10)** : `PATCH /api/v1/admin/publishers/{id}` (`referenceName`, `referencePhone`, audit `PUBLISHER_CORRECTED`, 409 sur une ligne purgée) va dans **M2-27b**. D'ici là, aucune donnée réelle n'existe.
- `PATCH /me`, `DELETE /me`, suppression chez Firebase, suppression pour inactivité, rapprochement mensuel : M2-31 (ADR 0007, point 6). D'ici là, aucun environnement n'est ouvert sur Internet.
- Email du compte : M2-33.
- Renouvellement d'un publisher après 12 mois : à prévoir avant décembre 2027, date des premières échéances.
- Délégation de la modération à une organisation : V2.

## 10. Charge et points pour le lead

- La tâche fait plutôt **1,5 DJ** : refus par défaut et tests de routes (0,25), compte et `GET /me` repris de StageKamp (0,25), publisher et invitation (0,5), endpoints admin et commande (0,5).
- Les endpoints admin des fiches de mosquées et de pompes funèbres (`organization` géré en `BACKOFFICE`, avec `verified_at` et `verified_by`) sont dans M2-27b, au sprint 4, avec la rectification de la personne de référence (P10). D'ici là, les tests et l'e2e insèrent les organisations en SQL, comme en M2-13.
