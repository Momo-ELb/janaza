# Revue vie privée : signalements anonymes (M2-14)

- **Statut** : brouillon
- **Date** : 2026-10-29
- **Rédigé par** : rôle `privacy-officer`, pour le fondateur. Ce n'est pas un avis juridique : ce brouillon doit être relu par un avocat avant la bêta publique (N8).
- **Périmètre** : branche `sprint-2`, commit `a644fb8`.
  - `docs/specs/M2-14-signalements.md` ;
  - `backend/src/main/resources/db/migration/V6__create_report.sql` ;
  - `backend/src/main/kotlin/be/mazipro/janaza/report/` ;
  - `api/SafeErrors.kt`, `api/ApiExceptionHandler.kt`, `api/RequestBodyLimitFilter.kt`, `application.yaml` ;
  - les tests `report/ReportApiTests.kt` et `report/ReportTableTests.kt`, `infra/compose.yaml`, `.github/workflows/e2e.yml`.
- **Références** :
  - ADR 0003 (points 1, 2, 4 et 7, pré-mortems 1 et 9, amendement du 2026-10-29) ;
  - ADR 0005 (points 1 et 3) et ADR 0007 (point 8) ;
  - `docs/legal/revue-adr-0003-0007.md` (R2, R4, R12, R13) ;
  - la revue équivalente de StageKamp, `StageKamp/docs/legal/e1-signalements.md`.
- **Méthode** : des scénarios concrets (ce qu'une famille ou un inconnu peut écrire, et par où ce texte peut ressortir), vérifiés dans le code. Les messages de journal de Spring, Tomcat et du pilote PostgreSQL cités en S2 ont été vérifiés dans les jars du cache Gradle (Spring Framework 7.0.10, Tomcat 11.0.27, pilote PostgreSQL 42.7.14). Les tests n'ont pas été relancés pour cette revue.

## 1. Résumé

Le code de M2-14 est bon pour la vie privée. Le signalement est anonyme : ni adresse IP, ni user-agent, ni compte, ni appareil. Le commentaire ne ressort ni dans la réponse, ni dans le journal d'une erreur 500, ni dans le message d'une violation de contrainte, et des tests le vérifient. Les signalements d'annonce sont refusés jusqu'à M2-16 : `announcement_id` sans clé étrangère ne crée aujourd'hui ni fuite ni orphelin.

Les risques sont ailleurs :
- **le futur usage de la table pour les annonces (C6)**. Le commentaire d'une demande de retrait contiendra souvent le nom du défunt. La règle actuelle de l'ADR 0003 le garde jusqu'à l'échéance de l'annonce, donc **après** le retrait ou le passage à l'anonymat, alors que l'ADR promet que le nom est alors effacé (S1) ;
- **les journaux en niveau `DEBUG` ou `TRACE`**. Spring y recopie le corps de la requête, donc le commentaire, et le pilote JDBC ses paramètres. L'ADR 0003 interdit ces niveaux en production, mais la configuration ne les verrouille que pour Spring Security (S2) ;
- **l'absence de purge** tant que M2-20 n'est pas livré. La route ne doit pas être joignable depuis Internet avant, et aucun mécanisme ne le garantit, à part l'ordre du calendrier (S3).

**Bilan** : 1 constat de gravité élevée, 4 moyens et 6 faibles (section 4).
- Rien ne bloque la fusion de M2-14. S2 et S6 sont de petits correctifs, à faire de préférence dans M2-14 même (moins d'une demi-journée à eux deux).
- S1 doit entrer dans l'ADR 0003 avant M2-16.
- S3, S8 et S9 sont des conditions de l'ouverture sur Internet (M2-37).

## 2. Ce qui est déjà bien

- **Rien sur l'expéditeur.** La table n'a ni IP, ni user-agent, ni compte, ni appareil, et un test vérifie la liste exacte de ses colonnes (`ReportTableTests`).
  - Le backend ne connaît même pas l'adresse IP du client : pas de `server.forward-headers-strategy`, pas de journal d'accès Tomcat, pas de filtre qui journalise les requêtes.
  - `AccountBearerTokenResolver` ignore l'en-tête `Authorization` hors de `/api/v1/me/**`. Un signalement envoyé avec un jeton reste donc anonyme, et un test le vérifie.
- **Corps borné et strict.**
  - 4 Kio au plus, coupés avant toute lecture (`RequestBodyLimitFilter`).
  - Une propriété inconnue (`email`, `telephone`) est refusée, jamais stockée.
- **Rien n'est recopié.**
  - La réponse 201 ne renvoie que `id`, `status` et `createdAt`.
  - Les messages d'erreur 400 sont des textes fixes, sauf le nom d'une propriété inconnue (S6).
- **Une erreur ne recopie pas la ligne** (ADR 0003, point 1 ; R4).
  - `logServerErrorDetail=false` est posé dans l'URL JDBC et dans les propriétés de Hikari. Un test le vérifie sur chaque connexion du pool.
  - Le gestionnaire des erreurs 500 ne journalise que les classes, le `SQLState`, la contrainte et l'endroit du code. Un test le vérifie avec un commentaire marqué `Fictif-Commentaire-Secret`.
- **Les contraintes de la base sont hors d'atteinte par l'API.** L'API valide déjà ce que vérifient les contraintes : longueur en points de code comme `char_length`, NUL, surrogat isolé, commentaire nettoyé. Une contrainte `CHECK` ne peut donc pas se déclencher sur une entrée de l'API, et produire un message avec le commentaire.
- **Course avec une suppression.** La fiche peut être supprimée entre la vérification et l'insertion. Le refus de la clé étrangère est alors rendu en 400 « unknown … », pas en 500.
- **Limite de débit sans donnée personnelle.** Les clés sont `organization:<uuid>` et `cemetery:<clé>`, créées seulement pour une fiche qui existe. La table en mémoire est bornée. Il n'y a ni IP, ni compte.
- **Rétention préparée.**
  - `expires_at` est écrit avec l'horloge injectée.
  - Une contrainte impose qu'une ligne purgée n'ait plus de commentaire.
  - `reviewed_at` est lié au statut.
- **Personne ne lit la table par l'API.** Il n'y a pas de route de lecture, pas d'export, pas de notification. Seul `ReportRepository.insert` touche la table.
- **Données de test fictives.** Les commentaires des tests ne contiennent aucune donnée personnelle (« Le numéro du service ne répond plus »).

## 3. Scénarios

| # | Scénario | Ce qui se passe au commit `a644fb8` | Constat |
| --- | --- | --- | --- |
| 1 | Sur la fiche d'un cimetière (`WRONG_CONTACT`), un fils écrit : « C'est pour enterrer mon père Fictif Exemple, mort du cancer hier, rappelez-moi au 0470 00 00 00. » | Accepté et stocké en clair dans `report.comment`. Absent de la réponse et des journaux au niveau `INFO`. Lisible seulement avec `psql` sur le serveur. **Aucune purge n'existe encore.** | S3 ; consignes de la section 6 |
| 2 | Le même texte, après M2-16, dans une demande de retrait (`WITHDRAWAL_REQUEST`) sur l'annonce de son père. | Selon l'ADR 0003 (point 7), le commentaire reste jusqu'à `expires_at` de l'annonce, même si l'annonce est retirée ou rendue anonyme une heure plus tard. | **S1** |
| 3 | Un inconnu insulte une mosquée, accuse une pompe funèbre d'escroquerie (« fausse annonce pour récolter de l'argent »), ou donne le portable d'un imam. | Même traitement que le scénario 1. Une allégation d'infraction relève peut-être de l'article 10. | Section 6 ; question 10 |
| 4 | Un client modifié envoie `{"type": "OTHER", "organizationId": "…", "Fictif Exemple est décédé du cancer": 1}`. | Réponse 400 : le nom de la propriété (jusqu'à 1 000 caractères) est recopié dans `detail` et `errors[].parameter`, et dans le message de l'exception. | S6 |
| 5 | Un soir d'incident, le fondateur passe `LOGGING_LEVEL_ORG_SPRINGFRAMEWORK_WEB=DEBUG` ou `LOGGING_LEVEL_ROOT=TRACE`. | Les journaux montrent `Read "application/json" to [ReportRequest(…, comment=Fictif Exemple…)]`. En `TRACE`, ils montrent aussi `Arguments: [ReportRequest(…)]` et `Setting SQL statement parameter value: column index 4, parameter value [Fictif Exemple…]`. | **S2** |
| 6 | Un bogue fait refuser la ligne par la base. | Réponse 500 sans détail, journal sans valeur (testé). Mais le journal du serveur PostgreSQL, dans sa configuration par défaut, écrit `DETAIL: Failing row contains (…)`. | S8 |
| 7 | Après M2-21, un script envoie 60 requêtes invalides par minute depuis plusieurs adresses. | La limite globale répond 429 à tout le monde. À 1 h du matin, la famille ne peut plus signaler « nom publié sans accord ». | S4 |
| 8 | La limite par IP du reverse proxy (M2-37) refuse des requêtes. | Avec nginx par défaut, chaque refus est écrit dans le journal d'erreurs avec l'IP du client et la ligne de requête. | S9 |
| 9 | Sentry est ajouté au backend (M2-38). | Selon sa configuration, le SDK peut envoyer aussi les exceptions déjà traitées (400) et le message brut des exceptions inattendues. | S5 |
| 10 | Qui lit le commentaire ? | Personne par l'API. Jusqu'au back-office (M2-28), le fondateur le lit avec `psql` sur le VPS. | Section 6 |
| 11 | `announcement_id` sans clé étrangère. | Toute requête qui nomme une annonce reçoit 400 « unknown announcement ». Aucune ligne ne peut en porter une, et aucune clé de limite n'est créée. Ni fuite, ni orphelin. | S10 (pour M2-16) |

## 4. Constats par gravité

### S1 — Le commentaire d'un signalement d'annonce survit au nom effacé (élevée, avant M2-16)

- **Où** :
  - ADR 0003, point 7, ligne « Commentaire de signalement » (« jusqu'à `expires_at` de l'annonce visée ») ;
  - ADR 0003, point 4 (« Le masquage est définitif : le nom est effacé, pas caché ») et point 6 (« **Au retrait** (`WITHDRAWN`), la même purge a lieu tout de suite : un nom n'a plus d'usage dans une annonce retirée ») ;
  - spec M2-14, section 8 (« échéance égale à celle de l'annonce »).
- **Scénario** :
  - À 1 h du matin, un fils clique sur « Le nom a été publié sans l'accord de la famille » et écrit : « Fictif Exemple est mon père, nous n'avons jamais donné notre accord, il est mort d'un cancer. »
  - L'annonce devient anonyme tout de suite, comme le veut l'ADR, et le nom est effacé de `announcement`.
  - Mais il reste dans `report.comment`, lié à l'annonce par `announcement_id`, jusqu'à J+7 après la prière. Il y reste avec le lien de parenté, la cause de décès et, souvent, un numéro de téléphone.
  - Même chose après un retrait (`WITHDRAWAL_REQUEST`) : l'annonce est purgée, le commentaire non.
- **Pourquoi c'est important** :
  - La promesse faite à la famille (« le nom est effacé ») devient fausse dans la table même qui a servi à la demander.
  - Le commentaire est relié à une annonce (mosquée, date, prière). Son auteur devient identifiable pour qui connaît la famille : le mot « anonyme » ne le protège plus.
  - Une cause de décès est une donnée que N5 interdit dans une annonce. Elle n'a pas sa place, non plus, dans une table gardée plus longtemps que le nom.
- **Correctif** :
  - ADR 0003, point 7. Remplacer la ligne :
    > | Commentaire de signalement | `report` | jusqu'à `expires_at` de l'annonce visée ; 90 jours pour une fiche | mise à `NULL`, `purged_at` ; ligne supprimée après 12 mois |

    par :
    > | Commentaire de signalement | `report` | fiche : 90 jours après l'envoi. Annonce : jusqu'à la décision de l'équipe, le retrait, le passage à l'anonymat ou l'expiration de l'annonce, au premier des quatre. Aucun commentaire sur un signalement `NAME_WITHOUT_CONSENT` | mise à `NULL`, `purged_at` ; ligne supprimée après 12 mois |
  - ADR 0003, point 2, puce `report`, ajouter :
    > - le commentaire d'un signalement d'annonce est effacé dans la transaction qui retire l'annonce, la rend anonyme ou la purge, et dans celle qui enregistre la décision de l'équipe. Un signalement `NAME_WITHOUT_CONSENT` n'a pas de commentaire : le masquage est automatique, et l'équipe vérifie le consentement avec le publisher, pas avec l'auteur, qu'elle ne peut pas joindre.
  - M2-16, migration :

    ```sql
    -- ADR 0003, point 7 (S1 of docs/legal/m2-14-signalements.md): no free text on a "name without consent" report.
    ALTER TABLE report ADD CONSTRAINT report_no_comment_on_name_report
        CHECK (type <> 'NAME_WITHOUT_CONSENT' OR comment IS NULL);
    ```

    L'API refuse alors un commentaire sur ce type, avec un message fixe : `comment` : « not accepted for this report type ». Le formulaire de la page (M2-29) n'affiche pas de champ pour ce bouton.
  - M2-18, M2-19 et M2-20 : dans la transaction qui retire l'annonce, la rend anonyme ou la purge :

    ```sql
    UPDATE report SET comment = NULL, purged_at = :now
     WHERE announcement_id = :announcementId AND purged_at IS NULL;
    ```

  - M2-28 : la décision sur un signalement d'annonce efface le commentaire dans la même requête :

    ```sql
    UPDATE report
       SET status = :status, reviewed_at = :now,
           comment   = CASE WHEN announcement_id IS NULL THEN comment ELSE NULL END,
           purged_at = CASE WHEN announcement_id IS NULL THEN purged_at ELSE :now END
     WHERE id = :id AND status = 'PENDING';
    ```

  - Test canari de l'ADR 0003 (pré-mortem 1) : ajouter un signalement `WITHDRAWAL_REQUEST` dont le commentaire contient le nom fictif unique. Après le retrait, vérifier que `SELECT count(*) FROM report WHERE comment LIKE '%Zorbec%'` vaut 0.

### S2 — En `DEBUG` ou `TRACE`, le commentaire part dans les journaux (moyenne, de préférence dans M2-14)

- **Où** :
  - `report/Report.kt`, lignes 19 à 44 : `ReportRequest` est une `data class`, et son `toString()` contient `comment` ;
  - `application.yaml`, lignes 63 à 67 : seul `org.springframework.security` est verrouillé à `INFO` ;
  - ADR 0003, point 1 : « en production, aucun journal `DEBUG` ou `TRACE` pour Spring Web, Jackson, Hibernate (`org.hibernate.orm.jdbc.bind`) ni Spring Security ».
- **Scénario** : voir le scénario 5. Messages vérifiés dans les jars :
  - `RequestResponseBodyMethodProcessor`, en `DEBUG` : `Read "…" to [ReportRequest(…)]`, coupé à 100 caractères ; en `TRACE`, le texte complet ;
  - `InvocableHandlerMethod`, en `TRACE` : `Arguments: [ReportRequest(…)]` ;
  - `ExceptionHandlerExceptionResolver`, en `DEBUG` : `Resolved [InvalidParameterException: …]`, avec le nom d'une propriété inconnue (S6) ;
  - `StatementCreatorUtils` (Spring JDBC), en `TRACE` : la valeur de chaque paramètre, donc le commentaire ;
  - `Http11InputBuffer` (Tomcat), en `DEBUG` : `Received [` suivi des octets bruts lus, qui peuvent contenir le corps (et l'en-tête `Authorization` sur `/me`) ;
  - pilote PostgreSQL, au niveau `FINEST` de java.util.logging : `FE=> Bind(…)` avec les paramètres. Le passage par le pont SLF4J de Spring Boot est à vérifier.
- **Pourquoi c'est important** :
  - Monter le niveau des journaux est le premier geste d'un développeur seul face à un incident de nuit.
  - Les journaux du conteneur ne sont pas purgés comme la base, et ils sont lus pendant le diagnostic, parfois avec un outil d'IA.
  - Avec C6, le commentaire contiendra des noms de défunts : c'est exactement ce que `CLAUDE.md` et N16 interdisent.
- **Correctif** :
  1. `report/Report.kt` : masquer le commentaire dans `toString()`, comme l'ADR 0003 le demande pour les objets qui portent un nom :

     ```kotlin
     // The comment may hold a name (ADR 0003, point 1): never in a log, even at DEBUG.
     override fun toString(): String =
         "ReportRequest(organizationId=$organizationId, cemeteryKey=$cemeteryKey, announcementId=$announcementId, " +
             "type=$type, comment=${if (comment == null) "null" else "<redacted>"})"
     ```

  2. `application.yaml` : verrouiller les journaux qui peuvent recopier une valeur, à la manière de Spring Security :

     ```yaml
     logging:
       level:
         # Never more than INFO, even when the root level is raised: these loggers print request bodies, handler
         # arguments, SQL parameters or raw request bytes, so a comment, a name or a token (ADR 0003, point 1; N16).
         org.springframework.security: INFO
         org.springframework.web: INFO
         org.springframework.http: INFO
         org.springframework.jdbc: INFO
         org.apache.coyote: INFO
         org.postgresql: INFO
         org.hibernate.SQL: INFO
         org.hibernate.orm.jdbc.bind: INFO
     ```

  3. Test (backend) : une classe de test avec `logging.level.root=TRACE` et `OutputCaptureExtension`. Elle envoie un signalement valide (201) puis un signalement invalide (400), tous deux avec `Fictif-Commentaire-Secret` dans le commentaire, et vérifie que le marqueur n'apparaît nulle part dans la sortie. Ce test échoue aujourd'hui, et passe avec les points 1 et 2.

### S3 — Pas de purge avant M2-20, et rien n'empêche d'ouvrir la route plus tôt (moyenne, avant l'ouverture sur Internet)

- **Où** : spec M2-14, section 5 (« sinon la route reste fermée sur le serveur ») ; `ReportController.kt`, la description OpenAPI promet déjà « Erased at the latest 3 months after it is sent ».
- **Scénario** : un déploiement de staging ou de bêta joignable depuis Internet arrive avant M2-20, par exemple pour tester l'app sur un vrai téléphone. N'importe qui peut écrire dans la table, et les commentaires y restent sans limite de durée, sauvegardes comprises.
- **Pourquoi c'est important** :
  - Article 5.1.e (limitation de la conservation).
  - La promesse de l'OpenAPI, puis celle du texte de l'app, serait fausse.
  - Un staging n'a pas de données réelles par construction, mais une route anonyme ouverte en reçoit malgré tout.
- **Correctif** :
  - Spec de M2-20, avec l'horloge injectée :

    ```sql
    -- Hourly job (M2-20): idempotent, a missed run is caught up by the next one. Logs counts only.
    UPDATE report SET comment = NULL, purged_at = :now
     WHERE purged_at IS NULL AND expires_at <= :now;
    DELETE FROM report WHERE created_at <= :now - interval '12 months';
    ```

    Les tests portent sur les bornes : 90 jours moins une minute, 90 jours, 90 jours plus une heure, et 12 mois.
  - M2-37, définition de « terminé » : « `POST /api/v1/reports` n'est joignable depuis Internet, staging compris, que si la purge des signalements de M2-20 tourne sur cet environnement. »
  - Si un environnement doit être ouvert avant M2-20, le reverse proxy répond 404 sur `POST /api/v1/reports`.

### S4 — La limite globale partagée peut bloquer la demande urgente d'une famille (moyenne, M2-21)

- **Où** : `ReportRateLimiter.kt`, ligne 24 (un seul seau `global`, 60 par minute) ; `ReportService.kt`, ligne 23 (compté sur toute requête, même invalide) ; spec M2-14, section 4 (risque déjà noté pour M2-21).
- **Scénario** : voir le scénario 7. Le flot peut aussi venir de signalements de fiches, sans rapport avec les annonces.
- **Pourquoi c'est important** :
  - « Le nom a été publié sans l'accord de la famille » est le seul moyen immédiat, la nuit, pour une famille qui n'a pas le lien secret (R2 de la revue des ADR).
  - Un 429 sans autre issue lui laisse le nom en ligne jusqu'au matin.
- **Correctif (M2-21)** :
  - Un seau global par sorte de cible : `announcementId` présent dans le corps, seau « annonce », sinon seau « fiche ». Chacun est compté sur toute requête.
  - La page d'annonce (M2-29) affiche, sur un 429, le délai d'attente et un autre moyen de joindre l'équipe (adresse « vie privée »).
  - Le lien de retrait immédiat (`/retrait/{jeton}`) ne passe pas par ce limiteur.

### S5 — Sentry pourrait recevoir ce que le journal ne garde pas (moyenne, M2-38)

- **Où** : ADR 0007, point 8 ; ADR 0003, point 1 (« ni dans l'événement reçu par le faux Sentry ») ; `ApiExceptionHandler.handleUnexpected`. Sentry n'est pas encore dans le backend.
- **Scénario** :
  - Le starter Sentry pour Spring Boot installe un résolveur d'exceptions. Selon son ordre, il peut capturer **toutes** les exceptions des contrôleurs, y compris celles que `ApiExceptionHandler` transforme en 400 (avec le nom d'une propriété inconnue, S6). Le réglage par défaut est à vérifier sur la version qui sera figée.
  - Pour une vraie erreur 500, il enverrait l'exception brute avec son message. C'est précisément ce que `describeSafely` évite d'écrire dans le journal : le message d'un convertisseur ou d'un analyseur peut citer la valeur refusée.
- **Correctif (M2-38)** :
  - Désactiver la capture automatique des exceptions des contrôleurs.
  - Envoyer à Sentry, depuis `handleUnexpected` seulement, un événement construit à partir de `describeSafely(exception)` : classes, `SQLState`, contrainte, pile d'appels, **sans aucun message d'exception**.
  - `send-default-pii=false`, `max-request-body-size=never`.
  - Un `beforeSend` qui vide `exception.values[].value`.
  - Un test e2e avec le faux Sentry et le marqueur de commentaire.

### S6 — Le nom d'une propriété inconnue est recopié dans la réponse 400 (faible, de préférence dans M2-14)

- **Où** :
  - `report/Report.kt`, ligne 57 (`ParameterError(it, "unknown property")`) ;
  - `ApiExceptionHandler.kt`, lignes 36 à 38 (message de l'exception) et 351 à 358 (`detail` et `errors`) ;
  - `application.yaml`, `max-name-length: 1000` ;
  - spec M2-14, section 3, qui prévoit cet écho alors qu'elle dit aussi « Aucune réponse ne recopie une valeur reçue ».
- **Scénario** : voir le scénario 4. L'app officielle n'enverra jamais une telle clé : seul un client modifié le fait.
- **Pourquoi c'est important** :
  - La réponse ne revient qu'à l'expéditeur, ce qui limite l'impact.
  - Mais le même texte est dans le message de l'exception. Il ressort donc par S2 (`Resolved [...]` en `DEBUG`) et S5 (Sentry).
  - La règle de l'ADR 0003 (« une réponse 400 ne recopie jamais la valeur reçue ») ne connaît pas d'exception.
- **Correctif** : ne recopier que les noms qui ressemblent à un nom de champ. Les tests `email` et `telephone` passent toujours.

  ```kotlin
  fun formatErrors(): List<ParameterError> =
      unknownProperties.keys
          .map { if (PROPERTY_NAME.matches(it)) ParameterError(it, "unknown property") else UNKNOWN_PROPERTY }
          .distinct() + listOfNotNull(targetError()) + commentErrors()

  // In the companion object: a property name worth quoting back; any other name could carry a value.
  private val PROPERTY_NAME = Regex("^[A-Za-z][A-Za-z0-9_]{0,31}$")
  private val UNKNOWN_PROPERTY = ParameterError("body", "unknown property")
  ```

  Ajouter un test : une clé de 200 caractères avec des espaces donne `body` : « unknown property », et la réponse ne contient pas la clé. Mettre à jour la ligne « Propriété inconnue » de la section 3 de la spec.

### S7 — Les tests ne couvrent pas tous les chemins du commentaire (faible, M2-14)

- **Où** :
  - `ReportTableTests` vérifie l'absence du marqueur dans les journaux, mais seulement sur le chemin du refus par la base ;
  - `ReportApiTests` vérifie la réponse, pas les journaux ;
  - `e2e/tests/api/reports.spec.ts`, prévu par la section 7 de la spec, n'existe pas dans `a644fb8`, et `.github/workflows/e2e.yml` (lignes 73 à 81) ne cherche que dans les journaux du conteneur `backend`.
- **Correctif** :
  - le test de S2, point 3 (chemins 201 et 400, avec tous les journaux au niveau `TRACE`) ;
  - pour l'e2e, utiliser un commentaire `Fictif-Commentaire-<runId>`. Le motif `Fictif` de l'étape existante le détecte déjà, sans ajouter `E2E-COMMENT-` ;
  - étendre cette étape aux journaux de `postgres` : `… logs --no-color backend postgres > stack.log`.

### S8 — Le journal du serveur PostgreSQL recopie la ligne refusée (faible, M2-37, mais peu coûteux tout de suite)

- **Où** : `infra/compose.yaml`, service `postgres` (lignes 9 à 24), sans réglage de journal ; spec M2-14, section 6 (renvoyé à M2-37).
- **Scénario** : `logServerErrorDetail=false` protège l'exception côté Java, pas le serveur. Avec `log_error_verbosity = default`, PostgreSQL écrit lui-même `DETAIL: Failing row contains (…)` dans son journal. Ce chemin est hors d'atteinte par l'API aujourd'hui, mais pas pour les contraintes d'`announcement` à venir, ni pour un bogue.
- **Correctif** : régler le serveur dès maintenant dans le fichier Compose commun. Le local, l'e2e et la production ont alors le même comportement, et le test de S7 le vérifie.

  ```yaml
  postgres:
    image: docker.io/postgis/postgis:18-3.6
    # ADR 0003, point 1 (R4): the server log never copies a refused row or a parameter.
    command: ["postgres", "-c", "log_error_verbosity=terse", "-c", "log_parameter_max_length_on_error=0"]
  ```

### S9 — Le reverse proxy écrit l'IP des requêtes qu'il limite (faible, M2-37)

- **Où** : ADR 0005, point 1 (« Le journal d'erreurs du proxy ne recopie ni la ligne de requête ni l'adresse IP (réglage à vérifier en M2-37) ») ; spec M2-14, section 4.
- **Scénario** : avec nginx, chaque requête refusée par `limit_req` produit une ligne de niveau `error` : `limiting requests, excess: … by zone "reports", client: 203.0.113.7, … request: "POST /api/v1/reports HTTP/1.1"`. Après M2-21, cette ligne dirait : « cette IP a envoyé beaucoup de signalements cette nuit-là », peut-être sur l'annonce d'un proche.
- **Correctif (M2-37)**, à adapter au proxy choisi :
  - nginx : `limit_req_status 429;` et `limit_req_log_level info;`, avec `error_log … warn;` pour les hôtes de Janaza, pour que ces refus ne soient pas écrits ;
  - pas de journal d'accès (ADR 0005) ;
  - pas d'en-tête `X-Forwarded-For` transmis au backend de Janaza : il n'en a pas besoin ;
  - vérification à la mise en service : provoquer des 429 depuis une IP de test, puis chercher cette IP dans les journaux du proxy (0 résultat attendu).

  Ni le backend ni la base ne doivent jamais compter par IP ou par compte. Une limite par compte rendrait le signalement nominatif, et révélerait par l'article 9 qu'un abonné suit une mosquée.

### S10 — Signalements d'annonce : clé étrangère, réponses et identifiant (faible, M2-16 et M2-21)

- **Où** : `V6__create_report.sql`, ligne 9 ; spec M2-14, section 8 ; ADR 0003, pré-mortem 9 (« le bouton n'existe que sur la page d'une annonce, qu'il faut avoir reçue par lien »).
- **Aujourd'hui** : ni fuite ni orphelin (scénario 11).
- **À faire en M2-16** :
  - ajouter la clé étrangère **validée**, pas `NOT VALID`. Une ligne orpheline, possible seulement par un SQL manuel, fait échouer la migration, et c'est le comportement voulu :

    ```sql
    ALTER TABLE report ADD CONSTRAINT report_announcement_id_fkey
        FOREIGN KEY (announcement_id) REFERENCES announcement (id) ON DELETE CASCADE;
    ```

    `ReportRepository` traduit cette contrainte en « unknown announcement », comme les deux autres ;
  - répondre le même « unknown announcement » pour une annonce inconnue, en brouillon, d'essai, retirée ou expirée, comme la page 404 unique (ADR 0005, point 3). Aucune réponse ne doit révéler qu'une annonce a existé ;
  - près de l'expiration, `report_expires_after_creation` peut refuser la ligne. Il faut traduire ce refus en « unknown announcement », pas en 500 ;
  - après un report de la date, l'`expires_at` copié dans `report` peut devenir plus court que celui de l'annonce. C'est sans danger, puisque l'effacement vient plus tôt, et la règle de S1 couvre le retrait.
- **À trancher en M2-21** (question 5) :
  - l'API accepte l'UUID de l'annonce. Si le flux public sans compte renvoie cet UUID, n'importe qui peut rendre anonymes toutes les annonces nominatives sans avoir reçu le lien, et la parade du pré-mortem 9 ne tient plus ;
  - au pire, une annonce devient anonyme, ce qui est l'état par défaut. Mais la file de l'équipe est noyée ;
  - parade possible : désigner l'annonce par son identifiant court dans le corps du signalement (`shortId`), qu'on ne connaît qu'avec le lien.

### S11 — Formulaires de l'app et de la page d'annonce (faible, M3-08 et M2-29)

- **Où** : spec M2-14, section 5 (texte d'information renvoyé à M3-08 et L-01) ; revue StageKamp E1, section 4.3.
- **Correctif** :
  - **Texte d'information visible avant d'écrire**, sous le champ (section 7), dans les ressources par langue, jamais en dur.
  - **Pas de jeton sur `POST /api/v1/reports`** : un plugin d'authentification Ktor l'ajoute souvent à toutes les requêtes. C'est la leçon de StageKamp. Ajouter un test avec un moteur HTTP simulé.
  - **Pas d'apprentissage du clavier** sur le champ commentaire, qui peut contenir le nom d'un défunt : `IME_FLAG_NO_PERSONALIZED_LEARNING` sur Android, comme pour le champ du nom (ADR 0003, point 4). `mobile-dev` vérifie comment le poser en Compose Multiplatform.
  - **Pas de correcteur en ligne dans le navigateur** : `spellcheck="false"` et `autocomplete="off"` sur le `<textarea>` de la page d'annonce. Le correcteur orthographique amélioré de Chrome envoie le texte saisi à Google. Le même réglage vaut pour le champ du nom dans le portail publisher (M2-25).
  - **Pas de brouillon enregistré** sur le disque (ou alors exclu de la sauvegarde Android), et aucun événement de mesure d'usage avec le commentaire.
  - **Si le formulaire de la page passe par le serveur Astro** (sans JavaScript), Astro ne journalise pas le corps et applique la même limite de 4 Kio.

## 5. Fiche du registre des traitements (brouillon)

Numéro à attribuer dans le registre (L-01). Les points marqués « à valider » dépendent des questions de la section 8.

| Rubrique | Contenu |
| --- | --- |
| Nom | Signalements d'erreur sur l'annuaire, et demandes d'un proche sur une annonce (B6, C6, F3) |
| Responsable du traitement | À désigner : personne physique ou société, avec une adresse de contact « vie privée » (question déjà ouverte dans la revue des ADR) |
| Finalités | 1. Corriger les fiches de l'annuaire (organisations, cimetières) après vérification humaine. 2. À partir de M2-16 : recevoir les demandes sur une annonce (retrait, nom publié sans accord, fausse annonce, erreur) et rendre l'annonce anonyme immédiatement sur « nom publié sans accord ». 3. Suivre la qualité des sources et des publishers, avec des lignes sans commentaire |
| Base légale | Article 6.1.f, intérêt légitime : exactitude de l'annuaire public (N8), respect de la volonté des familles (N5, C6), suivi de la qualité. Les données de l'article 9 ne sont pas demandées ; si elles arrivent dans un commentaire, elles sont effacées (question 7) |
| Personnes concernées | Auteurs des signalements, anonymes, mais identifiables par ce qu'ils écrivent, surtout sur une annonce. Tiers cités dans un commentaire : proches, employés d'une pompe funèbre ou d'une mosquée, personne de référence d'un publisher. Le défunt (hors RGPD selon le considérant 27, mais protégé par N5 ; question 8) |
| Données | Cible (organisation, cimetière ou annonce), type, commentaire facultatif de 500 caractères, statut, dates (envoi, décision, échéance, purge). **Jamais** : adresse IP, user-agent, compte, appareil, jeton |
| Données sensibles | Non demandées, mais possibles dans le commentaire : santé (cause de décès), conviction religieuse (contexte), allégations d'infraction (« fausse annonce pour récolter de l'argent », article 10). Mesures : texte d'information, aucun commentaire sur « nom publié sans accord » (à valider), effacement à la lecture, purge courte |
| Source | La personne elle-même : écran « Signaler une erreur » de l'app (M3-08), boutons de la page d'annonce (M2-29) |
| Destinataires | L'équipe Janaza seulement : avec `psql` sur le serveur jusqu'à M2-28, puis dans le back-office. Le publisher et l'organisation apprennent qu'un signalement existe, **jamais son commentaire** (ADR 0003, pré-mortem 1) |
| Sous-traitants | Hébergeur du VPS, de la base et des sauvegardes : Hetzner Online GmbH (Allemagne) ou Scaleway SAS (France), choix en attente. Contrat de sous-traitance (article 28), aucun transfert. Le reverse proxy tourne sur ce VPS : il voit l'IP en mémoire, pour la limite de débit, sans journal (S9). Sentry ne doit rien recevoir de ce traitement (S5). Aucun service Google ou Firebase n'intervient |
| Transferts hors UE | Aucun |
| Durées | Commentaire sur une fiche : 90 jours après l'envoi. Commentaire sur une annonce : jusqu'à la décision, le retrait, le passage à l'anonymat ou l'expiration de l'annonce, au premier des quatre, donc 17 jours au plus (S1, à valider). Ligne sans commentaire : 12 mois après l'envoi, puis suppression. Sauvegardes : 30 jours au plus après l'effacement en base. Limite de débit en mémoire : 1 heure par fiche, sans donnée personnelle. Limite par IP au proxy : la fenêtre de la règle, en mémoire seulement |
| Mesures de sécurité | Route sans compte, corps de 4 Kio au plus, propriétés inconnues refusées, aucune valeur reçue dans une réponse ou un journal (`logServerErrorDetail=false`, gestionnaire 500 sans message, journaux verrouillés à `INFO` après S2). Base non exposée sur le réseau, sauvegardes chiffrées. Lecture sans historique `psql`, jamais par un outil d'IA (section 6). Back-office : commentaire affiché comme du texte, bouton « Effacer le commentaire », pas d'export |
| Droits des personnes | L'auteur ne peut pas être identifié par Janaza (article 11). S'il cite son texte à l'adresse « vie privée », l'équipe l'efface et le confirme dans le mois |
| DPIA | Oui, dans la DPIA générale (L-01) : section « Signalements d'annonce », car il s'agit de familles en deuil, avec des données de l'article 9 possibles |

## 6. Lecture et modération en attendant le back-office (M2-28)

Ces consignes s'appliquent dès le premier signalement réel. Elles reprennent celles de StageKamp (E1, section 5).

**Accès** :
- lire la table uniquement par SSH sur le VPS : `PSQL_HISTORY=/dev/null psql …` ;
- **ne jamais** faire lire la table `report` par Claude Code ou un autre outil d'IA, ni la coller dans un chat, un email, une issue, un commit, un tableur ou une note.

**Traiter un signalement** :

1. Lire les signalements en attente :

   ```sql
   SELECT r.id, r.created_at, r.type, coalesce(o.name, c.name) AS fiche, r.comment
     FROM report r
     LEFT JOIN organization o ON o.id = r.organization_id
     LEFT JOIN cemetery c ON c.key = r.cemetery_key
    WHERE r.status = 'PENDING'
    ORDER BY r.created_at;
   ```

2. Vérifier l'information à la source (site de la commune, appel à l'organisation), jamais en cherchant l'auteur.
3. Corriger la fiche par une pull request de contenu (ADR 0006). Son titre et son message décrivent la correction (« numéro du service des inhumations mis à jour »), **sans recopier le commentaire**.
4. Clore le signalement :

   ```sql
   UPDATE report SET status = 'ACCEPTED', reviewed_at = now() WHERE id = '…';  -- ou 'REJECTED'
   ```

**Si le commentaire contient une donnée personnelle** (nom d'un défunt ou d'un proche, téléphone, email, cause de décès, adresse) :
- ne pas l'utiliser et ne pas contacter la personne, même si elle le demande : le canal est anonyme ;
- effacer le commentaire tout de suite, en gardant si besoin un résumé neutre :

  ```sql
  UPDATE report SET comment = NULL, purged_at = now() WHERE id = '…';
  ```

**Cas particuliers** :
- **Insulte ou accusation** contre une personne ou une organisation : effacer le commentaire, rejeter le signalement, ne transmettre le texte à personne et n'en garder aucune copie.
- **Une organisation demande une correction** : on ne peut pas vérifier son identité depuis un signalement anonyme. La recontacter par le contact professionnel de sa fiche.
- **Une personne demande l'effacement de son commentaire** : le retrouver par le texte qu'elle cite, toujours sans historique, l'effacer, et lui confirmer par écrit dans le mois.
- **Vague de spam** : supprimer les lignes en bloc (`DELETE FROM report WHERE status = 'PENDING' AND created_at BETWEEN … AND …`), puis revoir les limites de débit.

## 7. Textes d'information (brouillons)

À mettre dans les ressources par langue de l'app (M3-08) et de la page d'annonce (M2-29). Les textes d'annonce attendent les réponses aux questions 1 et 4, et la maquette de `ux-designer`.

### 7.1 Signalement d'une fiche

**Français** (brouillon) :
- Libellé : « Commentaire (facultatif) »
- Exemple dans le champ : « Ex. : ce numéro ne répond plus »
- Aide sous le champ : « Décrivez seulement l'erreur sur la fiche. Ce signalement est anonyme : nous ne pouvons pas vous répondre. N'écrivez ni votre nom, ni vos coordonnées, ni le nom d'un défunt ou d'un proche. Le commentaire est effacé au plus tard 3 mois après l'envoi. »
- Lien : « En savoir plus », vers la section « Signalements » de la politique de confidentialité
- Compteur : « 0/500 »

**Nederlands** (brouillon, **à faire relire par un locuteur natif : ce n'est pas un texte final**) :
- Label : « Opmerking (optioneel) »
- Voorbeeld in het veld : « Bv.: dit nummer antwoordt niet meer »
- Hulptekst : « Beschrijf alleen de fout in de fiche. Deze melding is anoniem: we kunnen er niet op antwoorden. Schrijf geen naam of contactgegevens, ook niet die van een overledene of een familielid. De opmerking wordt ten laatste 3 maanden na verzending gewist. »
- Link : « Meer info »
- Teller : « 0/500 »

Points pour le relecteur NL : « u » ou « je », selon le ton choisi pour toute l'app ; le mot pour « fiche ».

**Arabe** : à traduire. **Turc** : à traduire. Clés créées avec le statut « à traduire » (ADR 0008).

### 7.2 Demande de retrait d'une annonce (après M2-16, à valider)

**Français** (brouillon) :
- Aide sous le champ : « Ce message est lu par l'équipe Janaza, pas par la mosquée. Il est anonyme : nous ne pouvons pas vous répondre ici. N'écrivez ni le nom du défunt, ni vos coordonnées, ni la cause du décès. Le message est effacé dès que votre demande est traitée. »
- Pour le bouton « Le nom a été publié sans l'accord de la famille » : pas de champ. Une phrase de confirmation : « Le nom a été retiré de l'annonce. La mosquée et l'équipe Janaza sont prévenues. »

NL : brouillon à écrire avec le texte final, puis à faire relire par un locuteur natif. AR et TR : à traduire.

### 7.3 Paragraphe de la politique de confidentialité (brouillon FR, L-01)

> **Signalements.** Depuis une fiche de l'annuaire ou une page d'annonce, vous pouvez nous signaler une erreur ou demander le retrait d'une annonce. Nous n'enregistrons ni votre compte, ni votre adresse IP, ni votre appareil, et nous ne pouvons donc pas vous répondre. N'écrivez aucune donnée personnelle dans le commentaire, ni la vôtre, ni celle d'un défunt ou d'un proche. Nous utilisons le signalement uniquement pour corriger la fiche ou traiter la demande (intérêt légitime : l'exactitude de l'annuaire et le respect de la volonté des familles). Le commentaire sur une fiche est effacé au plus tard 3 mois après l'envoi ; le commentaire sur une annonce est effacé dès que la demande est traitée, et au plus tard quand l'annonce est effacée. Le signalement lui-même, sans commentaire, est supprimé après 12 mois. Nos sauvegardes sont écrasées au bout de 30 jours. Si vous avez écrit une donnée personnelle par erreur, écrivez-nous à [adresse vie privée] en citant le texte : nous l'effacerons.

Le mot « anonyme » est à valider par l'avocat (question 9).

## 8. Questions ouvertes

**Pour le fondateur** :
1. **Aucun commentaire sur « nom publié sans accord »** (S1) : d'accord ? Le masquage est automatique, et l'équipe vérifie le consentement avec le publisher.
2. **Effacer le commentaire d'un signalement d'annonce à la décision de l'équipe**, ou au retrait, au passage à l'anonymat ou à l'expiration s'ils viennent avant (S1) : d'accord ?
3. **Signalements de fiches** : 90 jours après l'envoi seulement, comme dans la spec, ou aussi 30 jours après la décision, comme dans StageKamp (E1, section 4.1) ? La seconde règle est plus protectrice. Elle coûte une ligne de SQL dans le job de M2-20.
4. **Une famille qui veut être rappelée** : la nuit, un fils écrira son numéro dans le commentaire, parce qu'il attend une réponse. Faut-il un canal de contact explicite (adresse « vie privée », téléphone de l'équipe en journée) affiché à côté du formulaire de retrait ? Ou un champ « me recontacter » facultatif, effacé à la décision ? Ce serait un nouveau traitement, à ajouter au registre.
5. **Identifier l'annonce par `shortId` plutôt que par son UUID** dans un signalement (S10), pour que seuls ceux qui ont reçu le lien puissent la rendre anonyme ?
6. **Ouverture d'un environnement sur Internet avant M2-20** : prévue (tests sur un vrai téléphone, staging) ? Si oui, la route des signalements y reste fermée (S3).

**Pour l'avocat** :

7. Une base légale de l'article 6.1.f suffit-elle pour les signalements d'annonce (C6) ? Que faire des données de l'article 9 (santé, conviction religieuse) écrites sans qu'on les demande dans un champ libre : l'effacement rapide et l'information préalable suffisent-ils, ou faut-il une exception de l'article 9.2 ?
8. Le considérant 27 exclut les données des personnes décédées du RGPD. Le droit belge (droit à l'image et à la vie privée exercé par les proches, loi du 30 juillet 2018) impose-t-il des règles pour un nom ou une cause de décès écrits dans un commentaire ? La règle produit N5 s'applique de toute façon.
9. Le mot « anonyme » est-il acceptable, alors que le commentaire d'un signalement d'annonce peut identifier son auteur pour qui connaît la famille ? Une demande d'accès ou d'effacement d'un auteur qu'on ne peut pas identifier relève-t-elle de l'article 11 ?
10. Une accusation de fausse annonce ou d'escroquerie dans un commentaire relève-t-elle de l'article 10 ? Faut-il l'effacer à la lecture, la transmettre, ou en garder une trace, et sur quelle base ?
