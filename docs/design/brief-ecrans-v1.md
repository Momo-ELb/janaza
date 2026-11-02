# Janaza BE — Brief de conception des écrans V1

> Document à donner à un outil de design (Claude Design) pour dessiner les écrans de la V1. Rédigé le 2026-11-02 à partir de `docs/PLAN.md` (source de vérité), des ADR 0003 à 0008, des specs du sprint 3 et des deux écrans déjà codés. En cas de contradiction, le plan et les ADR priment.

## 0. Ce qu'on attend de toi (l'outil de design)

1. Dessiner **les 78 écrans de la section 8** (31 dans l'app Android, 14 dans le portail publisher, 12 dans l'admin, 11 pages publiques, 10 textes système), en commençant par les 5 écrans clés de la section 7.
2. Format mobile : téléphone Android de 360 × 800 dp (et vérifier que tout tient sur 412 × 915 dp). Web : portail publisher utilisable sur téléphone **et** sur PC (1280 px) ; admin sur PC seulement.
3. Pour chaque écran mobile du parcours des 72 heures et des annonces, fournir **trois variantes** :
   - FR, thème clair (variante de référence) ;
   - FR, thème sombre ;
   - mise en page **arabe (RTL) miroir**, avec des textes de remplacement `[AR à traduire]` : tu n'écris **jamais** d'arabe ni de turc (des relecteurs humains fourniront les textes).
4. Montrer aussi chaque écran clé avec la **police système à 200 %** : rien ne doit être coupé, les boutons d'appel gardent leur hauteur et affichent le numéro.
5. Dessiner les **états** (vide, chargement, hors ligne, erreur, annonce anonymisée, retirée, expirée, règle à revérifier), pas seulement l'état nominal.
6. Données d'exemple **manifestement fictives** uniquement (section 10).
7. Réutiliser la direction visuelle de la section 5, qui est déjà dans le code. Ne pas inventer une nouvelle palette.

## 1. Le produit en une page

**Janaza BE** (nom de travail) est une app mobile Android, gratuite, qui :

- guide les familles musulmanes de Belgique dans les **72 heures qui suivent un décès** (quoi faire, qui appeler, quels documents) ;
- cartographie les **cimetières** avec parcelle musulmane ou multiconfessionnelle, et l'**annuaire vérifié** (mosquées avec salle de lavage, pompes funèbres musulmanes, consulats, numéros d'urgence) ;
- diffuse les **annonces de prière funéraire (janaza)** publiées par des mosquées et pompes funèbres vérifiées.

Promesse V1 : « Dans les 72 heures, tu sais quoi faire, où aller et à quelle heure est la prière. »

Positionnement : « Le guide neutre et vérifié des funérailles musulmanes en Belgique, dans ta langue, même à 3 h du matin. » Trois piliers : **neutralité** (aucune fédération, aucun rite privilégié), **vérification** (chaque règle et chaque publisher sont contrôlés et datés), **sobriété** (rien n'est vendu à une famille en deuil).

Lancement public : **Bruxelles seule, le 31 mai 2027**, en FR, NL, AR et TR dès le premier jour. Bêta fermée du 22 mars au 14 mai 2027.

## 2. Pour qui on dessine

| Persona | Situation | Ce qu'elle attend |
|---|---|---|
| **Samira**, 38 ans, fille du défunt | Son père meurt à 3 h du matin à l'hôpital, à Molenbeek. Elle parle FR, sa mère surtout arabe. Inhumation ici ou rapatriement au Maroc : pas décidé | Un ordre des choses à faire, qui appeler maintenant, les pièces à préparer, le coût réel de chaque option |
| **Mehmet**, 52 ans, fils aîné | Famille turque à Gand, membre du fonds funéraire de la Diyanet | Savoir ce que couvre le fonds, trouver la mosquée pour le lavage et la prière, prévenir la communauté |
| **Imam ou secrétaire de mosquée** | 2 à 10 janazas par mois, prévient aujourd'hui par WhatsApp | Publier une annonce en **moins de 60 secondes**, souvent depuis son téléphone, sans gérer de commentaires |
| **Pompe funèbre musulmane** | Organise lavage, transport, documents, rapatriement | Être trouvée par les familles, publier l'heure de la prière convenue avec la mosquée |
| **Équipe Janaza** (admin) | Une à quelques personnes | Vérifier les publishers, tenir les fiches à jour, traiter les signalements en moins d'une heure |

**État d'esprit de l'utilisateur principal** : en état de choc, souvent la nuit, parfois sans parler couramment le FR ni le NL, le téléphone tenu d'une main, peut-être sans réseau à l'hôpital.

Critères d'acceptation qui doivent guider le design :

- Une famille à Molenbeek, à 3 h du matin, **sans réseau**, trouve en **moins de 60 secondes** qui appeler et quels documents préparer.
- Une secrétaire de mosquée publie une janaza en **moins de 60 secondes** depuis son téléphone ; les abonnés la reçoivent en moins de 2 minutes.

## 3. Règles de conception non négociables

### 3.1 Lisibilité et accessibilité (N2, N3)

- Chaque écran du parcours se **lit en 5 secondes** : un titre, une action principale, peu de texte.
- **Police grande par défaut** : corps de texte à 20 sp, rien sous 16 sp. Tailles en sp, la taille système s'applique jusqu'à 200 %.
- **Contraste AAA (7:1)** pour tout texte du parcours, en clair et en sombre. Composants non textuels (bordures, icônes, boutons radio) : 3:1 au moins.
- **Boutons d'appel de 56 dp minimum** ; toute zone tactile fait 48 dp minimum ; lignes de réponse de l'écran d'entrée à 64 dp.
- **Utilisable d'une main** : actions principales en bas de l'écran, à portée du pouce.
- **RTL complet pour l'arabe** : mise en page miroir (flèches, icônes directionnelles, alignements, ordre des colonnes). Les numéros de téléphone restent toujours de gauche à droite, même dans une mise en page RTL.
- Lecteur d'écran (TalkBack) : chaque bouton a un libellé parlé complet (par exemple « Appeler le Service fictif, +32 2 000 00 00 »).
- Pas d'information portée par la couleur seule (toujours un texte ou une icône en plus).

### 3.2 Sobriété (N1, section 9 du plan)

- **Aucune publicité, aucune gamification** (pas de badge de progression, pas de série, pas de score, pas de confetti quand on coche une étape).
- **Aucune offre commerciale**, rien à vendre ni à payer pour une famille. Pas de prix affichés pour les pompes funèbres, pas d'avis, pas de note, pas d'étoiles.
- Annuaire trié **par ordre alphabétique ou par distance**, jamais par « mise en avant ».
- Les seules notifications sont les annonces auxquelles l'utilisateur s'est abonné et les rappels des étapes qu'il a lui-même cochées.
- Ton : sobre, respectueux, direct, sans formule commerciale ni émotionnelle appuyée. Pas d'emoji. Pas d'illustration enfantine.

### 3.3 Neutralité (N12)

- L'app **n'arbitre aucune question de rite ou de calendrier**. Pour toute question de rite : renvoi vers la mosquée choisie (« Pour toute question sur le rite, adressez-vous à votre mosquée »).
- **Pas d'horaires de prière calculés** en V1 : les annonces disent « après Dhuhr », « après Asr », etc. ; une fiche mosquée n'affiche que ce que la mosquée publie elle-même.
- Le comparatif « pas encore décidé » (inhumation en Belgique ou rapatriement) présente les faits **sans recommandation**.
- Une **charte de neutralité** est consultable dans l'app.

### 3.4 Confiance et exactitude (N10, N11, E2)

- Chaque règle (délai, document, condition d'un cimetière) affiche sa **région**, sa **source** (lien ou interlocuteur) et sa **date de vérification**.
- Au-delà de **180 jours** sans revérification, la règle s'affiche avec un **avertissement** visible (« Vérifié le 3 avril 2026, il y a plus de 6 mois. Confirmez auprès de … »). Toujours une date absolue, jamais « il y a 3 mois ».
- Chaque fiche (cimetière, mosquée, pompe funèbre, consulat) porte un badge **« Vérifié le JJ/MM/AAAA »**.
- Chaque checklist indique **qui l'a relue** : le nom des organisations si elles l'acceptent, sinon « Relu par une mosquée et une pompe funèbre partenaires ».
- Pendant la **bêta fermée** seulement, une checklist pas encore relue s'affiche avec un bandeau : « Version en cours de relecture — vérifiez auprès de votre pompe funèbre ».
- **Signalement d'erreur en 2 taps** sur chaque fiche.

### 3.5 Hors ligne (A4, N4)

- Le parcours des 72 heures et l'annuaire fonctionnent **hors ligne** après la première ouverture (cache complet, mise à jour silencieuse).
- Un indicateur discret signale le mode hors ligne et l'âge des données, sans bloquer la lecture.
- Ce qui exige le réseau (flux d'annonces, abonnement, signalement, partage) l'explique clairement et propose de réessayer.

## 4. Règles d'affichage des données sensibles

Ces règles changent ce qui apparaît à l'écran. Elles sont strictes.

### 4.1 Le défunt (N5, ADR 0003)

- **Anonyme par défaut** : « Un frère de la communauté » / « Une sœur de la communauté ».
- Le **nom** n'apparaît que si le publisher a coché « la famille consent à la publication du nom ».
- **Jamais** : cause du décès, photo, date de naissance, âge, adresse de la famille. Pas de veillée ni de condoléances en V1.
- Le nom consenti est affiché **jusqu'au lendemain de la prière**, puis effacé. L'annonce reste visible **sans nom jusqu'à J+7**, puis elle disparaît. Aucun historique public.
- Le nom **n'apparaît jamais** dans une notification push, un email, un fichier d'agenda (.ics), un aperçu de lien (WhatsApp) ni un texte de partage. Côté public, seuls l'écran d'annonce de l'app et la page web d'annonce l'affichent ; côté interne, le portail du publisher et le détail d'une annonce dans l'admin (liste fermée en 4.6).
- Dans le **flux d'annonces sans compte**, les annonces sont anonymes ; le nom est réservé aux abonnés et aux personnes qui ont le lien.
- Un nom **ne peut pas être ajouté** après la publication ; le publisher peut seulement corriger son orthographe.
- Un proche peut faire **masquer le nom immédiatement** (« Le nom a été publié sans notre accord ») : masquage instantané, sans commentaire libre, puis l'app affiche le contact de l'équipe. Aucune coordonnée de la famille n'est demandée.

### 4.2 Cycle de vie d'une annonce (ce que voit le public)

| Moment | Ce qui s'affiche |
|---|---|
| Publiée, nom consenti | Nom (app et page web seulement), mosquée, date, « après <prière> », lieu de prière, lieu d'inhumation si connu, langue de la cérémonie |
| Publiée, anonyme | « Un frère / Une sœur de la communauté » + les mêmes informations pratiques |
| Corrigée (heure ou lieu) ou reportée (plus tard, dans les 10 jours) | Mention « Informations mises à jour », **sans l'heure de la correction** ; un seul push « mise à jour » |
| Lendemain de la prière | Le nom disparaît ; l'annonce devient anonyme |
| Retirée (publisher, équipe ou proche) | « Annonce retirée », puis elle disparaît |
| J+7 après la prière | Effacée : lien mort, page « Cette annonce n'est plus disponible » |

Sur une annonce, **pas de commentaire, pas de réaction, pas de compteur de vues**. Actions possibles : « Ajouter à mon agenda », « Partager », « Retirer cette annonce » (pour un proche) et le masquage du nom.

### 4.3 La famille (N6)

- **Aucun compte** pour le parcours des 72 heures, la carte et l'annuaire.
- L'état de la checklist (étapes cochées, prénom du proche à qui une étape est attribuée) reste **sur le téléphone**.
- Le **partage** de la checklist est chiffré sur le téléphone, ne s'ouvre **que dans l'app** en V1, et **expire après 30 jours**. Le dire clairement à l'écran.

### 4.4 Comptes et mesure d'usage (D1, N9, F4)

- Compte léger (lien par email ou Google) **seulement** pour recevoir les annonces.
- **Suppression du compte en 1 tap** (avec confirmation). Compte inactif supprimé après 12 mois, avec un avertissement 30 jours avant.
- Compteurs d'usage (checklists commencées et terminées) **seulement avec accord explicite**, demandé **hors du premier écran**, anonymes, sans identifiant d'appareil. Refuser doit être aussi simple qu'accepter.

### 4.5 Textes système imposés

- **Notification push** (jamais de nom) : « Prière de janaza — <mosquée>, après <prière> ». Mise à jour : une seule notification « Annonce mise à jour — <mosquée> ».
- **Email de repli** (si le push n'arrive pas en 2 minutes) : date, prière et lien, **sans nom du défunt ni de la mosquée**, avec un lien de désinscription.

### 4.6 Où le nom du défunt peut apparaître (liste fermée par écran)

- Le nom n'apparaît que dans **M-18** (détail d'annonce de l'app, abonné), **W-01** (page d'annonce), **P-05 à P-10** (portail) et **A-04** (admin, détail seulement). Jamais ailleurs : ni notification, ni email, ni agenda, ni aperçu de lien, ni texte de partage, ni titre de page, ni flux public, ni liste admin.
- Affiché seulement si l'API le renvoie (`deceasedName` non nul) **et** avant `nameVisibleUntil` (l'app compare à l'heure du téléphone, sans recalculer l'échéance). Sinon : la formule selon `gender` (« Un frère de la communauté », « Une sœur de la communauté »).
- Jamais : cause de décès, âge, date de naissance, photo, nom d'un proche, adresse de la famille.

## 5. Direction visuelle (déjà dans le code)

Ambiance : calme, digne, lisible ; vert profond et tons pierre chaude, beaucoup d'espace, cartes à coins arrondis. Pas de noir et or « funéraire », pas d'imagerie religieuse décorative (pas de croissant, de mosquée stylisée ni de calligraphie en ornement).

### 5.1 Couleurs (Material 3, pas de couleur dynamique)

| Rôle | Clair | Sombre |
|---|---|---|
| primary (bouton d'appel, action principale) | `#0B4D3B` | `#92D6BE` |
| onPrimary | `#FFFFFF` | `#00241A` |
| primaryContainer | `#D3EBDF` | `#0E4A39` |
| onPrimaryContainer | `#00281D` | `#C8F0DF` |
| secondary | `#4A4536` | `#D6CDB8` |
| secondaryContainer (badge « Maintenant ») | `#EAE3D3` | `#3A3529` |
| onSecondaryContainer | `#2B261B` | `#EDE4D0` |
| background | `#FAF8F5` | `#111413` |
| onBackground | `#1B1C1A` | `#E3E6E3` |
| surface (cartes) | `#FFFFFF` | `#1A1E1C` |
| onSurface | `#1B1C1A` | `#E3E6E3` |
| surfaceVariant / surfaceContainer | `#F1EEE8` | `#252A27` |
| onSurfaceVariant | `#3E423F` | `#C9CEC9` |
| outline | `#5C625E` | `#8E948F` |
| error | `#8C1D18` | `#FFB4AB` |

Toute nouvelle paire texte/fond doit atteindre 7:1 sur le parcours des 72 heures.

### 5.2 Typographie (police système, Roboto sur Android)

| Style | Taille / interligne | Graisse | Usage |
|---|---|---|---|
| headlineMedium | 30 / 38 sp | SemiBold | Titre d'écran important |
| headlineSmall | 26 / 34 sp | SemiBold | Titre d'écran |
| titleLarge | 24 / 32 sp | SemiBold | Titre de carte d'étape |
| titleMedium | 22 / 30 sp | SemiBold | Question, titre de section |
| titleSmall | 18 / 26 sp | SemiBold | Libellé (« Qui », « Où ») |
| bodyLarge | 20 / 28 sp | Regular | Texte courant |
| bodyMedium | 18 / 26 sp | Regular | Texte secondaire |
| bodySmall | 16 / 24 sp | Regular | Mentions (source, date) — minimum absolu |
| labelLarge | 20 / 28 sp | SemiBold | Boutons |

### 5.3 Espacements et formes

- Grille de 4 dp : 4, 8, 16, 24, 32. Marge latérale de 16 dp.
- Coins arrondis de 16 dp ; bordure 1 dp, bordure de sélection 3 dp ; icônes 28 dp.
- Zone tactile 48 dp minimum ; bouton d'appel 56 dp minimum ; ligne de réponse 64 dp.
- Icônes Material (contour), toujours accompagnées d'un texte.

### 5.4 Les deux écrans déjà codés (à garder cohérents)

1. **Écran d'entrée (A1, M-02)** : titre « Les premières 72 heures », intro « Répondez à deux questions. Vous verrez ensuite les étapes, dans l'ordre. » ; question « Où a eu lieu le décès ? » avec deux groupes de boutons radio en cartes de 64 dp, « Région » (Bruxelles, Flandre, Wallonie) et « Lieu » (À l'hôpital, À domicile) ; question « Quelle destination envisagez-vous ? » avec cinq cartes (Inhumation en Belgique, Rapatriement au Maroc, Rapatriement en Turquie, Autre pays, Pas encore décidé) et la mention « Vous pourrez changer d'avis plus tard. » ; barre basse fixe avec « Répondez aux deux questions pour voir les étapes. » et le bouton plein « Voir les étapes → », désactivé tant que les deux réponses manquent.
2. **« Vos étapes » (M-03 / M-04, une seule carte pour l'instant)** : barre haute avec flèche retour ; carte d'étape avec badge « Maintenant », titre (« Exemple fictif : prévenir le service d'exemple »), nom du service et horaires (« Joignable 24 h sur 24 »), grand bouton vert « Appeler maintenant » avec le numéro sur deux lignes, séparateur, puis trois rubriques avec icône : **Qui**, **Où**, **Documents** (liste à puces).

Ces deux écrans sont des squelettes du spike RTL : tu peux proposer mieux (la checklist complète par moment manque sur « Vos étapes », voir M-03), en gardant le style.

### 5.5 Grille, mise en page et navigation

| Surface | Référence | Colonnes | Marges | Largeur max du contenu |
| --- | --- | --- | --- | --- |
| App Android | 360 × 800 dp (captures M3-02) | 1 | `ScreenGutter` 16 dp | 600 dp, centré (tablette, pliable) |
| Portail publisher | mobile d'abord, 360 px | 1 | 16 px ; 24 px dès 600 px | 640 px (formulaire) ; dès 1024 px, navigation latérale de 240 px |
| Admin | bureau, 1280 px (minimum 1024) | 12 | 24 px | 1440 px ; navigation latérale 240 px |
| Pages publiques | mobile, 360 px | 1 | 16 px ; 24 px dès 600 px | 40 rem (≈ 65 caractères, mesure lisible) |

- **Une main** : l'action principale est dans le tiers bas de l'écran, dans une barre d'action collante (`ContinueBar` de l'écran d'entrée, à généraliser). La barre du haut ne porte que « Retour » et, au plus, une action secondaire.
- **Navigation de l'app** : barre du bas à 4 entrées, libellés toujours visibles (jamais d'icône seule) : « Étapes », « Lieux », « Annonces », « Plus ». Ordre inversé en RTL. Libellés sur deux lignes permis (néerlandais et turc plus longs).
- **Règle des 5 secondes** : chaque écran a un seul titre qui dit ce qu'il est, et une seule action principale (bouton plein `primary`). Le reste est secondaire (contour) ou tertiaire (texte).

### 5.6 Couleurs d'état à ajouter (proposition, contrastes calculés)

Toutes les paires texte/fond du parcours atteignent 7:1 (AAA), en clair et en sombre (`JanazaColorsContrastTest`). **Tokens à ajouter** (proposition, ratios calculés le 2026-11-02, à intégrer au test) :

| Token proposé | Clair | Sombre | Ratio texte | Usage |
| --- | --- | --- | --- | --- |
| `warningContainer` / `onWarningContainer` | `#FBEFD5` / `#3D2A00` | `#3A2E12` / `#F6E3B8` | 12,0 / 10,5 | règle de plus de 180 jours (N10), « À vérifier », bandeau de relecture |
| `warningOutline` (icône, bordure) | `#8A5A00` | `#D9A640` | 5,9 / 7,6 (≥ 3:1 composant) | bordure gauche (côté début) du bandeau |
| `infoContainer` / `onInfoContainer` | `#DCEAF5` / `#0F2F4A` | `#1B3247` / `#D3E6F7` | 11,2 / 10,3 | hors ligne, langue de repli |
| `errorContainer` / `onErrorContainer` | `#F9DEDC` / `#410E0B` | `#5C1712` / `#FFDAD6` | 12,8 / 10,2 | erreurs, actions définitives |

- **Jamais la couleur seule** : chaque état porte une icône et un texte.
- Actions définitives (retirer, supprimer, masquer le nom) : bouton contour `error`, jamais un bouton plein `primary`.
- **Web** : mêmes valeurs en propriétés personnalisées (`--jz-primary`, `--jz-on-primary`, `--jz-warning-container`…), `prefers-color-scheme` pour le sombre.


### 5.7 Mode sombre

- Par défaut, le thème suit le système. **Proposition** : réglage « Clair / Sombre / Comme le téléphone » dans M-27 (Q8).
- Fond `#111413` (pas de noir pur), surfaces plus claires pour l'élévation, pas d'ombre portée. Pas de couleur saturée en grande surface la nuit : le bouton d'appel garde `primary` (`#92D6BE` sur `#00241A`).
- Carte : style sombre des tuiles si le fournisseur le permet (Q15).


### 5.8 RTL et langues (ADR 0008)

- Uniquement `start` / `end` ; icônes directionnelles `AutoMirrored` (flèches, chevrons, liste). Le contrôle `RtlDirectionGuardTest` l'impose.
- Numéros, heures, URL : toujours de gauche à droite (`TextDirection.Ltr` ; LRI…PDI dans une phrase). Noms d'organisation, adresses, libellés de source, noms de défunt en alphabet latin : isolés (FSI…PDI, `Bidi.firstStrong`). Chiffres latins dans toutes les langues.
- Texte servi en FR dans une interface en NL, AR ou TR (`lang` ≠ langue de l'UI) : isolé et marqué de sa langue pour que TalkBack le lise avec la voix française.
- Longueurs : prévoir +50 % (pseudo-locale `en-XA`) ; aucun bouton à largeur fixe ; les libellés passent à la ligne.
- Langue de l'app choisie dans l'app, indépendante du téléphone (API de langue par app).


### 5.9 Ton, iconographie, formats

- Vouvoiement, phrases courtes, verbes d'action. Pas de condoléances formatées, pas d'émoji, pas de point d'exclamation.
- **Aucune imagerie religieuse** (ni croissant, ni coupole, ni minaret, ni calligraphie) ; pictogrammes Material neutres ; pas de photo, jamais de photo d'un défunt.
- **Interdits partout** (N1, C4) : publicité, offre commerciale, prix de pompes funèbres, avis, classement, réaction, commentaire public, compteur de vues ou d'abonnés, badge, série, pourcentage de progression, « recommandé ».
- **Données honnêtes** : dates absolues (« Vérifié le 28 octobre 2026 »), jamais « il y a 3 mois » ; valeur inconnue affichée « Inconnu — à vérifier auprès de … », jamais masquée ni devinée ; places disponibles affichées seulement si une source les publie.
- Formats : « jeudi 3 décembre 2026 », « 13:30 », numéros au format international avec espaces (« +32 2 000 00 00 »).

## 6. Requirements fonctionnels V1

### Epic A — Les 72 heures (parcours guidé, sans compte)

- **A1** Premier écran : deux questions seulement. Où a eu lieu le décès (région ; hôpital ou domicile) et quelle destination est envisagée (inhumation en Belgique, rapatriement Maroc, Turquie, autre pays, pas encore décidé). Le parcours s'adapte. Au lancement, seule la région Bruxelles-Capitale a du contenu.
- **A2** Checklist ordonnée par moment : **maintenant**, **dans les 24 h**, **dans les 72 h**, **après**. Étapes types : constat et certificat médical, déclaration à la commune, lavage (ghusl) et linceul, prière, inhumation ou rapatriement, documents consulaires, assurance ou fonds funéraire. Chaque étape : qui, où, quels documents, coût indicatif, durée, source officielle et date de vérification.
- **A3** Chaque étape peut être **cochée**, **attribuée à un proche** (prénom, sans compte) et **partagée** (partage chiffré, dans l'app, 30 jours).
- **A4** Contenu en FR, NL, AR (RTL) et TR, consultable hors ligne après le premier chargement.
- **A5** Un bouton **« Appeler maintenant »** par étape (pompe funèbre de garde, mosquée, consulat, commune), avec les horaires.
- **A6** Mode **« pas encore décidé »** : comparatif inhumation en Belgique / rapatriement (délais, coûts, documents, qui peut assister), sans recommandation.

### Epic B — Carte et annuaire (sans compte)

- **B1** Cimetières avec parcelle musulmane ou multiconfessionnelle : adresse, commune gestionnaire, conditions d'accès (résidents ou non, concessions obligatoires, durée, linceul autorisé ou non, orientation), contact, places disponibles **seulement si une source les publie**, dernière vérification. Les cimetières prévus mais pas encore ouverts ne sont pas affichés.
- **B2** Mosquées : adresse, langues de prêche, salle de lavage mortuaire (oui/non), contact janaza, horaires publiés par la mosquée elle-même.
- **B3** Pompes funèbres musulmanes : zones couvertes (au niveau de la région en V1), services (lavage, transport, rapatriement par pays), garde 24/7, contact. Pas d'avis, pas de prix.
- **B4** Consulats et autorités (Maroc, Turquie, puis selon la demande) : documents exigés pour le rapatriement, horaires, contact.
- **B5** Recherche par géolocalisation ou par commune ; filtres par type (cimetière, mosquée, pompe funèbre, consulat) et par condition (linceul autorisé, ouvert aux non-résidents). Carte MapLibre + OpenStreetMap, avec une vue liste équivalente (la carte n'est jamais le seul accès).
- **B6** Signalement d'erreur en 2 taps sur chaque fiche.

### Epic C — Annonces de janaza

- **C1** Seuls les publishers vérifiés publient. Formulaire : défunt (anonyme par défaut, nom seulement avec consentement), genre (pour « un frère / une sœur »), mosquée, date, prière (après Fajr, Dhuhr, Asr, Maghrib, Isha), heure estimée, lieu de prière, lieu d'inhumation si connu, langue de la cérémonie.
- **C2** Case **« La famille consent à la publication du nom »** ; sans elle, l'annonce est anonyme et le champ nom n'est pas envoyé.
- **C3** Diffusion : push aux abonnés de la zone (commune + rayon) et aux abonnés de la mosquée ; page publique partageable par lien court, pour WhatsApp.
- **C4** Pas de commentaire, pas de réaction, pas de compteur. Actions : « Ajouter à mon agenda », partager, retirer (proche).
- **C5** Effacement automatique 7 jours après la prière ; aucun historique public. Le publisher garde un **journal privé sans nom** pendant 12 mois.
- **C6** Retrait immédiat à la demande d'un proche (lien « Retirer cette annonce », qui prévient le publisher et l'équipe).
- Date de prière : dans les 10 prochains jours ; report possible vers plus tard, dans la limite de 10 jours.

### Epic D — Comptes et abonnements

- **D1** Famille : aucun compte pour A et B. Pour recevoir les annonces : compte léger (lien par email ou Google), zones suivies (commune + rayon) et mosquées suivies, langue des notifications.
- **D2** Publisher : compte créé par l'équipe après vérification manuelle (appel, document), rattaché à une organisation, avec un **code d'invitation** ; plusieurs personnes par organisation. Une notice d'information s'affiche avant la saisie du code.
- **D3** Préférences : heures silencieuses, push ou email, par mosquée.

### Epic E — Modération et qualité

- **E1** Pendant l'appel de vérification, le nouveau publisher fait avec l'équipe une **annonce test fictive** ; ensuite ses annonces sont diffusées immédiatement, avec relecture a posteriori par l'équipe.
- **E2** Badge « vérifié le » sur chaque fiche ; rappel interne de revérification au-delà de 90 jours.
- **E3** Journal d'audit de chaque publication, modification, retrait.

### Epic F — Back-office web (usage interne)

- **F1** État des imports de checklists (les checklists sont écrites en YAML dans le dépôt et importées, pas éditées dans l'admin) : version, région × destination × langue, sources, relecteur, date.
- **F2** Gestion des fiches (mosquées, pompes funèbres ; cimetières et consulats en lecture, car ils viennent du dépôt) et des publishers (vérification, code d'invitation affiché une seule fois, révocation).
- **F3** Relecture a posteriori des annonces publiées et file des signalements (les signalements d'annonce d'abord).
- **F4** Tableau de bord : annonces publiées, abonnés par zone, checklists commencées et terminées (compteurs anonymes consentis), fiches à revérifier.

## 7. Surfaces et priorités

| Surface | Techno | Utilisateurs | Priorité de design |
|---|---|---|---|
| App Android | Kotlin Multiplatform, Compose (Material 3) | Familles, abonnés | **P1** : parcours des 72 heures ; **P2** : carte, annuaire, annonces, abonnements |
| Portail publisher | Angular, web responsive | Mosquées, pompes funèbres | **P2** : formulaire d'annonce en 60 s, journal privé |
| Admin | Angular, web PC | Équipe Janaza | **P3** |
| Pages publiques | Astro, rendu serveur | Toute personne qui reçoit le lien | **P2** : page d'annonce (`noindex`) ; **P3** : page cimetière |
| Textes système | Push, email | Abonnés | **P2** |

Le plan prévoit des maquettes des **5 écrans clés** (tâche M1-03), à dessiner en premier :

1. M-02 — Écran d'entrée (deux questions).
2. M-03 — Vos étapes (checklist par moment).
3. M-04 — Détail d'une étape, avec « Appeler maintenant ».
4. M-16 et M-18 — Flux d'annonces et détail d'une annonce.
5. P-04 — Formulaire d'annonce du publisher, sur téléphone.

Ordre conseillé ensuite : le reste du parcours des 72 heures (M-05 à M-09, M-31), puis carte et annuaire (M-10 à M-15), annonces et abonnements (M-17 à M-26), réglages (M-01, M-27 à M-30), page d'annonce publique (W-01 à W-06), le reste du portail (P), les textes système (S), puis l'admin (A).

## 8. Inventaire des écrans

Inventaire établi par le rôle `ux-designer` le 2026-11-02 à partir du plan, des ADR, des specs et du code. Les lignes **Données** citent les champs de l'API : elles servent à savoir quelles informations existent, pas à les afficher telles quelles. Les textes FR sont des brouillons à valider ; « proposition » signale un choix de design que les documents ne tranchent pas (à dessiner, et à marquer comme tel). Les identifiants C-01 à C-24 renvoient aux composants partagés (section 8.7).

| Surface | Préfixe | Nombre | Écrans |
| --- | --- | --- | --- |
| App Android (familles, abonnés) | M | 31 | M-01 à M-31 |
| Portail publisher (`web-admin/publisher`) | P | 14 | P-01 à P-14 |
| Admin (`web-admin/admin`) | A | 12 | A-01 à A-12 |
| Pages publiques (`web-public`, Astro) | W | 11 | W-01 à W-11 |
| Surfaces système (notifications, emails, agenda, partage) | S | 10 | S-01 à S-10 |
| **Total** | | **78** | |

Statut de chaque écran : **V1** (au calendrier M0-M3), **V1 à confirmer** (dépend d'une question ouverte, section 11), **post-V1** (listé pour mémoire, pas à dessiner).

### 8.1 App Android (M)

Base existante : M-02 (`EntryScreen`) et la carte d'étape (`StepCard`) de M-04, construites pendant le spike M3-02.

**Valable pour tous les écrans des sections 8.1 à 8.4, sauf mention contraire** : règles 5.8 (RTL, isolation des numéros et des noms, +50 % de longueur) et 4.6 (nom du défunt) ; états non cités = composant C-20 (squelette au chargement, message et « Réessayer » en erreur) et C-10 (hors ligne) ; captures FR, `ar-XB` et police à 200 %, en clair et en sombre, pour les écrans des 72 heures (M-02 à M-09) et des annonces (M-16 à M-19) (ADR 0008, M3-12).

#### M-01 · Choisir la langue — V1

- **But** : lire l'app dans sa langue, même sur le téléphone d'un proche (A4, N3, ADR 0008 point 6).
- **Contenu** :
  1. Titre bilingue en FR et dans la langue du téléphone si elle est l'une des quatre.
  2. Quatre boutons de 64 dp, chacun écrit **dans sa propre langue et son écriture** : « Français », « Nederlands », « [AR à traduire : nom de l'arabe en arabe] », « [TR à traduire : nom du turc en turc] ». Pas de drapeau (un drapeau désigne un pays, pas une langue).
  3. Mention : « Vous pourrez changer de langue à tout moment (bouton en haut de l'écran). »
- **Actions** : un tap sur une langue applique la langue et ferme. Entrée : premier lancement (proposition : feuille affichée seulement si la langue du téléphone n'est pas FR, NL, AR ou TR, Q1) ; bouton « Langue » de la barre du haut de M-02 ; M-27. Sortie : M-02.
- **États** : langue sans traduction relue → l'option reste proposée ; l'app affiche ensuite le bandeau de repli FR (composant C-09). Hors ligne : sans effet (les ressources d'UI sont dans l'app).
- **Données** : aucune API. Langue gardée sur le téléphone ; copiée dans `account.language` si un compte existe (M-24).
- **A11y / RTL** : chaque bouton porte l'attribut de langue de son libellé (TalkBack lit l'arabe avec une voix arabe). L'écran bascule en RTL dès le choix de l'arabe.

#### M-02 · Les premières 72 heures (entrée) — V1, existant

- **But** : deux questions, puis les étapes (A1, N2, N4).
- **Contenu** (existant, `strings.xml`) :
  1. Barre du haut : bouton « Langue » (icône + code, côté fin), rien d'autre.
  2. Titre « Les premières 72 heures » (`headlineMedium`) ; intro « Répondez à deux questions. Vous verrez ensuite les étapes, dans l'ordre. »
  3. Question 1 « Où a eu lieu le décès ? » : groupe « Région » (Bruxelles, Flandre, Wallonie), groupe « Lieu » (À l'hôpital, À domicile). Lignes d'option de 64 dp, bouton radio côté début.
  4. Question 2 « Quelle destination envisagez-vous ? » : Inhumation en Belgique, Rapatriement au Maroc, Rapatriement en Turquie, Autre pays, Pas encore décidé ; aide « Vous pourrez changer d'avis plus tard. »
  5. Barre collante : « Voir les étapes » (plein, flèche AutoMirrored) ; tant que les deux questions ne sont pas répondues, aide « Répondez aux deux questions pour voir les étapes. »
- **Jamais** : nom, âge, cause du décès, compte, question sur le rite.
- **Actions** : principale « Voir les étapes » → M-03 (ou M-07 si « Pas encore décidé »). Secondaire « Langue » → M-01.
- **États** :
  - Réponses déjà données : l'app rouvre directement M-03 ; M-02 revient par « Modifier mes réponses » (proposition).
  - Flandre ou Wallonie au lancement (Bruxelles seule) : M-03 affiche l'état « pas encore disponible » (Q2).
  - Hors ligne avant tout premier chargement : M-31.
- **Données** : aucune API ici ; `JourneyAnswers` (région, lieu, destination) reste sur le téléphone (N6). La sélection appelle ensuite `GET /api/v1/checklists/{region}/{destination}?lang=` (déjà en cache).
- **A11y / RTL** : en RTL le titre commence à 16 dp du bord droit (captures `A1-entry_ar-XB_rtl_*`) ; à 200 %, le libellé « Voir les étapes » passe à la ligne et garde sa flèche. Les groupes sont annoncés comme groupes de boutons radio. Lisible en 5 s : un titre, deux questions, un bouton.

#### M-03 · Vos étapes (checklist) — V1

- **But** : l'ordre des choses à faire et qui appeler maintenant, hors ligne (A2, A3, A5, N4, N10, N11, critère « 60 secondes »).
- **Contenu** (haut → bas) :
  1. Barre du haut : « Retour » (vers M-02), titre « Vos étapes ».
  2. Rappel des réponses : « Bruxelles · À l'hôpital · Inhumation en Belgique » + lien « Modifier ».
  3. Bandeaux, dans cet ordre, seulement s'ils s'appliquent : relecture (C-08, statut ≠ `PUBLISHED`) ; ancienneté (C-07, `stale` au niveau checklist) ; langue de repli (C-09, `fallback`) ; hors ligne (C-10).
  4. Bascule à deux segments : « Étapes » | « Documents » (proposition, pour « quels documents préparer » en 60 s).
  5. **Vue Étapes** : sections par moment, en-tête `titleMedium` : « Maintenant », « Dans les 24 heures », « Dans les 72 heures », « Après ». Étapes de « Maintenant » **dépliées** : carte d'étape (C-03) avec le premier bouton d'appel visible sans défilement, même à 200 %. Autres sections : cartes repliées (titre, « Qui », nombre de documents, case « Fait », prénom attribué). Une étape faite reste à sa place, case cochée, texte non barré.
  6. **Vue Documents** : documents à apporter (`role = BRING`) des étapes non faites, groupés par étape dans l'ordre ; chaque groupe renvoie à son étape et garde son pied de source.
  7. Pied de liste : bloc de relecture (C-08) « Relu par … » ; rappel N12 « Pour les questions de rite, adressez-vous à votre mosquée. » ; bouton « Partager ces étapes » (→ M-08) ; carte discrète d'accord aux compteurs (M-28, une seule fois, Q9).
- **Jamais** : barre ou pourcentage de progression, félicitation, nom du défunt, offre commerciale, recommandation de destination.
- **Actions** : principale = le bouton d'appel de la première étape « Maintenant » (C-04). Secondaires : cocher (C-05), ouvrir une étape (→ M-04), partager (→ M-08), modifier les réponses (→ M-02).
- **États** :
  - Chargement (premier passage en ligne seulement) : squelette de trois cartes, pas d'indicateur tournant plein écran.
  - Hors ligne avec cache : liste complète + bandeau « Hors ligne · informations du 2 novembre 2026 ». `stale` recalculé avec la date du téléphone.
  - 404 (checklist absente, par exemple Flandre au lancement) : « Les étapes pour cette situation ne sont pas encore disponibles. » + boutons « Voir les pompes funèbres de garde » (→ M-11 filtré) et « Modifier mes réponses ».
  - `REPATRIATION_OTHER` sans fiche consulat du pays : comportement à définir (Q12).
  - Erreur réseau sans cache : M-31.
- **Données** (`GET /api/v1/checklists/{region}/{destination}?lang=`) : `status`, `fallback`, `reviewers[]` (`type`, `name`, `reviewedAt`), `oldestVerifiedAt`, `stale`, `steps[]` (`id`, `moment`, `deathPlaces` filtré en local selon le lieu du décès, `title`, `who`, `documents[]`, `calls[]`, `stale`). État local (SQLDelight, exclu des sauvegardes) : étapes cochées, prénoms attribués.
- **A11y / RTL** : en-têtes de section marqués `heading` ; case « Fait » annoncée « Étape faite : <titre> » ; en RTL la case et les chevrons passent du côté droit. Ordre de lecture TalkBack : bandeaux, puis première étape.

#### M-04 · Détail d'une étape — V1 (carte existante, à compléter)

- **But** : tout ce qu'il faut pour une étape : qui appeler, qui, où, documents, coût, durée, source, date de vérification, relecteurs (A2, A3, A5, N10, N11, N12).
- **Contenu** (ordre confirmé : contact et « Appeler maintenant » juste sous le titre, point de revue M1-03) :
  1. Pastille de moment (C-02) ; titre (`titleLarge`).
  2. Si `toVerify` : bandeau « À vérifier » (C-07, variante) : « Les sources ne concordent pas ou rien n'est publié. Demandez à <organisation>. » + bouton d'appel vers `toVerify.ask`.
  3. Contact : nom (`titleSmall`), horaires (« Joignable 24 h sur 24 » / « Ouvert maintenant, jusqu'à 17:00 » / « Fermé maintenant, ouvre lundi à 09:00 » / « Horaires inconnus »).
  4. Bouton(s) d'appel (C-04) : un par entrée de `calls[]` ; le premier plein, les suivants en contour, tous de 56 dp. Sans clé (`organizationId` nul) : « Choisir qui appeler » → M-05.
  5. `details` (si présent), puis « Qui », « Où », « Documents » (deux sous-listes : « À apporter » `BRING`, « Vous recevrez » `RECEIVE` ; liste vide → « Aucun document »).
  6. « Coût indicatif » : `FREE` « Gratuit » ; `RANGE` « De 150 à 400 € » (+ `note`) ; `UNKNOWN` « Coût non publié » (+ `note`). « Durée » : texte, ou « Durée non publiée » si nulle.
  7. Pour les étapes de lavage et de prière : « Pour les questions de rite, adressez-vous à votre mosquée. » + « Appeler ma mosquée » (N12).
  8. Pied de source (C-06) : chaque source (libellé + lien), « Vérifié le 28 octobre 2026 » ; avertissement si `stale`. Bloc « Relu par … » (`reviewedBy`, C-08).
  9. Barre collante du bas : « Marquer comme fait » (bascule) · « Confier à un proche » (→ M-06). Navigation « Étape précédente / suivante » (chevrons AutoMirrored).
- **Jamais** : prix d'une pompe funèbre, avis, conseil religieux, nom du défunt.
- **Actions** : principale « Appeler maintenant » (ouvre le composeur, `ACTION_DIAL` : pas de permission d'appel, la personne confirme). Secondaires : fait, confier, sources (lien externe), étape suivante.
- **États** : hors ligne → identique (cache), liens de source marqués « nécessite internet » ; fiche liée retirée (`organizationId` nul après import) → « Choisir qui appeler » ; règle `stale` → avertissement visible sans dépliage ; texte servi en FR → isolé et marqué.
- **Données** : `steps[i]` : `moment`, `title`, `details`, `who`, `where`, `documents[]` (`role`, `text`), `cost` (`kind`, `minEur`, `maxEur`, `note`), `duration`, `calls[]` (`kind`, `organizationId`, `cemeteryKey`), `sources[]` (`label`, `url`), `verifiedAt`, `stale`, `toVerify.ask`, `reviewedBy[]` + `reviewers[]` du niveau checklist. Contacts : copie locale de `GET /api/v1/organizations` (`name`, `phones[]` : `number`, `label`, `alwaysOpen`, `hours`, `timeZone`).
- **A11y / RTL** : bouton d'appel annoncé « Appeler maintenant : Pompes funèbres Fictif, +32 2 000 00 00 » (nom isolé `Bidi.firstStrong`, point de revue M3-05 ; numéro isolé LRI…PDI). Numéro affiché LTR dans le bouton. À 200 % le bouton garde 56 dp et le numéro (test existant).

#### M-05 · Choisir qui appeler (feuille) — V1

- **But** : quand une étape dit « appelez une pompe funèbre de garde / votre mosquée / la commune du décès / le consulat / un cimetière » sans fiche précise, choisir dans l'annuaire local (A5, schéma `call_target` sans clé).
- **Contenu** : titre selon `kind` (« Pompes funèbres de garde », « Choisir votre mosquée », « Commune du décès », « Consulat du Maroc », « Cimetières ») ; filtre « Joignables maintenant » ; liste de lignes (C-12) avec nom, commune, distance si position, badge « 24 h/24 », et un bouton d'appel de 56 dp par ligne ; case « Retenir ce choix pour mes étapes » (mosquée, commune : gardé sur le téléphone).
- **Jamais** : tri sponsorisé, « recommandé », avis. Tri : par distance si la position est autorisée, sinon alphabétique (plan, section 12).
- **Actions** : appeler directement depuis la ligne ; ouvrir la fiche (→ M-14).
- **États** : liste vide (aucune pompe funèbre de garde connue) → « Aucune fiche de ce type pour la région. » + numéro d'urgence 112 (Q3) ; hors ligne → copie locale.
- **Données** : copie locale de `GET /api/v1/organizations` filtrée par `type`, `onCall`, `country` (consulat du pays de destination), `region` ; `GET /api/v1/communes?region=` ; `GET /api/v1/cemeteries`.
- **A11y / RTL** : feuille plein écran à 200 % ; poignée et « Fermer » de 48 dp ; ordre mirroir.

#### M-06 · Confier l'étape à un proche (feuille) — V1

- **But** : attribuer une étape à un prénom, sans compte (A3, N6).
- **Contenu** : titre « Confier cette étape » ; champ « Prénom » (clavier sans apprentissage, `IME_FLAG_NO_PERSONALIZED_LEARNING`), prénoms déjà utilisés en pastilles ; mention « Ce prénom reste sur ce téléphone, et dans le partage chiffré si vous en créez un. » ; « Enregistrer » ; « Retirer l'attribution ».
- **Jamais** : nom de famille demandé, numéro de téléphone, contacts du téléphone.
- **États** : partage actif → mention « Les personnes du partage verront ce prénom. »
- **Données** : état local uniquement ; inclus dans le chiffré de `checklist_share` si partage (M3-06).
- **A11y / RTL** : champ en direction automatique (prénom latin dans une UI arabe isolé).

#### M-07 · Comparer les options (« Pas encore décidé ») — V1

- **But** : comparer inhumation en Belgique et rapatriements, sans recommandation (A6, N12).
- **Contenu** :
  1. Titre « Comparer les options » ; phrase fixe : « Cette comparaison ne recommande aucune option. Pour les questions de rite, adressez-vous à votre mosquée. »
  2. Un bloc par critère (pas un tableau, illisible à 360 dp) : « Délais », « Coût indicatif », « Documents principaux », « Qui peut assister ». Dans chaque bloc, une ligne par destination, toujours dans l'ordre fixe : Inhumation en Belgique, Rapatriement au Maroc, Rapatriement en Turquie, Autre pays. Chaque ligne avec son pied de source compact (date de vérification ; avertissement `stale`).
  3. Bandeau de relecture par destination si son statut ≠ `PUBLISHED`.
  4. En bas, une ligne par destination : « Voir les étapes : Rapatriement au Maroc » (→ M-03 avec cette destination).
- **Jamais** : score, badge « recommandé », ordre changeant, coût total calculé par l'app.
- **États** : `comparison` vide → « La comparaison n'est pas encore disponible. » + lien vers les étapes de chaque destination servable ; valeur `UNKNOWN` → « Non publié ».
- **Données** : `GET /api/v1/checklists/{region}/UNDECIDED?lang=` → `comparison[]` (`destination`, `status`, `reviewers`, `summary.delay`, `summary.cost`, `summary.documents`, `summary.attendance`, chacun avec `sources`, `verifiedAt`, `stale`, `toVerify`).
- **A11y / RTL** : chaque ligne annoncée « Rapatriement au Maroc, délais : … » ; blocs marqués `heading`.

#### M-08 · Partager ces étapes — V1

- **But** : partager l'avancement avec des proches par un lien chiffré qui expire après 30 jours (A3, N6, ADR 0003).
- **Contenu** :
  1. Titre « Partager ces étapes ».
  2. Ce qui est partagé : « Les étapes cochées et les prénoms attribués. » Ce qui ne l'est pas : rien d'autre.
  3. Garanties, trois lignes courtes : « Chiffré sur votre téléphone : Janaza ne peut pas le lire. » ; « Le lien s'ouvre seulement dans l'app Janaza. » ; « Il expire le 2 décembre 2026 (30 jours). »
  4. Bouton principal « Créer le lien et partager » → feuille de partage Android.
  5. Partage actif : « Partage actif jusqu'au 2 décembre 2026 » ; « Mis à jour à 03:12 » ; « Partager le lien à nouveau » ; « Arrêter le partage » (contour `error`, confirmation : « Le lien ne marchera plus pour personne. »).
- **Jamais** : aperçu du lien avec le contenu ; destination ou région dans le texte de partage. Texte de partage proposé : « Voici nos étapes dans l'app Janaza : <lien> » (le lien porte la clé dans son fragment).
- **États** : hors ligne → « Le lien sera créé au retour du réseau » (bouton désactivé avec raison) ; modifications en attente d'envoi → « Changements en attente d'envoi » ; conflit de révision → fusion automatique et message « Un proche a mis à jour les étapes. » (règle de fusion : Q11) ; partage expiré → retour à l'état initial avec « Le partage a expiré le … ».
- **Données** : API `checklist_share` de M3-06 (contrat à écrire) : création (jeton, `expiresAt`), lecture du chiffré, écriture avec clé d'écriture et `revision`, suppression. Clé dans le fragment uniquement.
- **A11y / RTL** : date d'expiration en clair ; l'URL n'est jamais lue par TalkBack (bouton « Copier le lien »).

#### M-09 · Étapes partagées avec vous — V1

- **But** : ouvrir un lien de partage reçu (`/partage/{jeton}#clé`) dans l'app (A3, ADR 0003).
- **Contenu** : titre « Étapes partagées avec vous » ; résumé déchiffré : région, destination, « 5 étapes faites », prénoms attribués ; mention d'expiration ; boutons « Ouvrir ces étapes » (principal) et, si l'appareil a déjà ses propres étapes, choix « Remplacer mes étapes » / « Garder les miennes » (Q11).
- **États** : jeton inconnu, expiré ou partage arrêté → « Ce partage n'est plus disponible. Il expire après 30 jours ou a été arrêté. » ; fragment absent → « Lien incomplet. Demandez à la personne de vous le renvoyer. » ; hors ligne → « Connectez-vous pour ouvrir ce partage. »
- **Données** : lecture du chiffré par jeton (M3-06), déchiffrement local.
- **A11y / RTL** : prénoms isolés (FSI…PDI).

#### M-10 · Carte des lieux — V1

- **But** : voir cimetières, mosquées, pompes funèbres, consulats autour de soi (B1–B5).
- **Contenu** : carte MapLibre (attribution « © contributeurs OpenStreetMap » visible) ; en haut, champ « Commune ou nom » et puces de type ; bouton « Ma position » (côté fin, bas) ; marqueurs distincts par **forme et pictogramme** (pas la couleur seule), sans symbole religieux ; tap sur un marqueur → carte d'aperçu en bas (nom, type, commune, distance, bouton « Appeler » si numéro, « Voir la fiche ») ; bascule « Liste » (→ M-11).
- **Jamais** : cimetières prévus (`PLANNED`) en V1 ; publicité ; classement.
- **États** : position refusée → carte centrée sur Bruxelles, message « Votre position reste sur le téléphone. Autorisez-la pour trier par distance. » ; tuiles indisponibles hors ligne → fond neutre + « Carte indisponible hors ligne. La liste reste disponible. » + bascule Liste (Q15) ; aucun résultat dans la zone → « Aucun lieu ici. Élargissez la zone. »
- **Données** : copie locale de `GET /api/v1/organizations` et `GET /api/v1/cemeteries` (`location`, `type`, `plotType`, `name`, `commune`, `phones`). Position du téléphone utilisée en local seulement.
- **A11y / RTL** : la carte n'est pas le seul chemin : chaque lieu est accessible par M-11. Commandes de zoom côté fin, mirroir en RTL. Marqueurs avec description TalkBack.

#### M-11 · Annuaire (liste et recherche) — V1

- **But** : trouver un lieu par commune ou position, hors ligne (B1–B5, N4).
- **Contenu** : champ « Commune ou nom » ; onglets « Cimetières », « Mosquées », « Pompes funèbres », « Consulats et autorités » ; puces de filtre actives (→ M-12) ; tri « Par distance » / « Par nom » ; lignes C-12 ; en pied : « Annuaire vérifié par l'équipe. Mis à jour le 2 novembre 2026. »
- **Jamais** : avis, prix, mise en avant payée.
- **États** : vide → « Aucun lieu ne correspond. Les lieux dont la condition est inconnue restent affichés. » ; hors ligne → bandeau C-10, données locales ; chargement (première ouverture) → squelette.
- **Données** : `GET /api/v1/organizations?lang=&region=BRUSSELS` et `GET /api/v1/cemeteries?lang=&region=BRUSSELS` synchronisés en entier, filtrés en local ; `GET /api/v1/communes?region=`.
- **A11y / RTL** : onglets défilables, ordre mirroir ; noms officiels isolés.

#### M-12 · Filtres de l'annuaire (feuille) — V1

- **But** : filtrer par condition sans cacher l'inconnu (B5, M2-13).
- **Contenu** : cimetières : « Linceul accepté » (exclut seulement `NOT_ALLOWED`), « Accessible aux habitants de… » (choix de commune, exclut seulement `RESIDENTS_ONLY` sans cette commune), type de parcelle ; mosquées : « Salle de lavage » ; pompes funèbres : « De garde 24 h/24 », « Rapatriement vers… » (pays) ; aide fixe : « Un lieu dont la condition est inconnue reste affiché, marqué « à vérifier ». » ; « Appliquer » (principal), « Effacer les filtres ».
- **Données** : filtrage local sur les champs `conditions.shroud`, `conditions.residents`, `plotType`, `washingRoom`, `onCall`, `repatriationCountries`.

#### M-13 · Fiche cimetière — V1

- **But** : conditions d'accès, contacts, places si publiées, source et date (B1, N10).
- **Contenu** :
  1. Nom (`titleLarge`), nom NL si différent ; type « Carré musulman » / « Parcelle multiconfessionnelle » ; commune ; badge « Vérifié le 28 octobre 2026 » (C-06 compact).
  2. Bouton d'appel du gestionnaire ou du service des cimetières (56 dp) ; « Géré par <gestionnaire> ».
  3. Adresse + « Itinéraire » (lien `geo:`) ; adresse absente → « Accès non publié : demandez au gestionnaire. »
  4. « Conditions » — une ligne par condition, chacune avec valeur ou « Inconnu — à vérifier auprès du gestionnaire » (C-11) :
     - Habitants : « Réservé aux habitants de : Anderlecht » / « Ouvert à tous » ;
     - Concession : « Obligatoire · concession pour 3 corps · 30 ou 50 ans » / « Non obligatoire » ;
     - Linceul : « Accepté par le gestionnaire » / « Non accepté par le gestionnaire » ;
     - Orientation : « Vers la qibla, selon le gestionnaire » / « Autre, selon le gestionnaire » (déclaration rapportée, N12).
  5. « Places disponibles » **seulement si `places` est non nul** : « 120 places, selon <source>, au 15 janvier 2027 » + `stale`. Sinon le bloc n'existe pas (ni « 0 », ni « inconnu »).
  6. Autres contacts (téléphones avec horaires, email, site) ; `note`.
  7. Pied de source (C-06) + avertissement 180 jours ; « Signaler une erreur » (→ M-15).
- **Jamais** : estimation de places, appréciation, photo, annonces liées.
- **États** : `stale` → bandeau en tête de fiche ; hors ligne → identique ; fiche retirée depuis la synchronisation → « Cette fiche n'est plus disponible. »
- **Données** : `CemeteryView` : `key`, `name`, `nameNl`, `plotType`, `commune`, `manager` (`name`, `type`), `address`, `location`, `conditions` (`residents.rule`, `residents.communes`, `concession.rule`, `concession.bodies`, `concession.durationsYears`, `shroud`, `orientation`), `places` (`available`, `sources`, `verifiedAt`, `stale`), `phones[]`, `email`, `website`, `note`, `sources[]`, `verifiedAt`, `stale`.
- **A11y / RTL** : chaque condition est une paire libellé/valeur fusionnée pour TalkBack ; « Inconnu » lu explicitement.

#### M-14 · Fiche organisation (mosquée, pompes funèbres, consulat, autorité) — V1

- **But** : contacts vérifiés et informations pratiques (B2, B3, B4, E2).
- **Contenu commun** : nom, type, commune, badge « Vérifié le … » ; bouton d'appel principal (56 dp) ; autres numéros avec libellé (« Standard », « État civil », « Service des cimetières », « Contact janaza », « Permanence », « Centre d'appels ») et horaires ; adresse + « Itinéraire » ; email, site ; pied de source ; « Signaler une erreur » (→ M-15).
- **Variante mosquée** : « Contact janaza » en premier ; « Langues : arabe, français » (`languages`) ; « Salle de lavage : Oui / Non / Inconnu » ; boutons « Voir les annonces de cette mosquée » (→ M-16 filtré) et « Suivre les annonces » (→ M-20 ou M-23). **Pas d'horaires de prière en V1** (M2-13, Q16).
- **Variante pompes funèbres** : badge « De garde 24 h/24 » (`onCall`) ; services (« Lavage », « Transport », « Rapatriement : Maroc, Turquie ») ; « Zones couvertes : Bruxelles » ; « Suivre les annonces » si elle publie. **Jamais de prix ni d'avis** (B3).
- **Variante consulat** : pays ; « Compétence » (`jurisdiction`, texte sourcé) ; « Documents exigés » (`documents`, sourcés, avec `toVerify` éventuel) ; horaires.
- **Variante commune / intercommunale** : état civil, service des cimetières, horaires ; `details`.
- **Données** : `OrganizationView` : `id`, `key`, `type`, `name`, `nameNl`, `address`, `commune`, `region`, `location`, `languages`, `phones[]`, `email`, `website`, `onCall`, `washingRoom`, `services`, `repatriationCountries`, `serviceRegions`, `country`, `jurisdiction`, `documents`, `note`, `sources`, `verifiedAt`, `stale`.
- **A11y / RTL** : un contact personnel n'est jamais affiché (N7) ; un portable de service n'apparaît que s'il est confirmé public (schéma).

#### M-15 · Signaler une erreur sur une fiche (feuille, 2 taps) — V1

- **But** : signaler en deux taps : ouvrir, choisir le type (B6, M2-14, S11).
- **Contenu** :
  1. Titre « Signaler une erreur ».
  2. Champ facultatif replié « Ajouter un détail (facultatif) » : libellé « Commentaire (facultatif) », exemple « Ex. : ce numéro ne répond plus », aide « Décrivez seulement l'erreur sur la fiche. Ce signalement est anonyme : nous ne pouvons pas vous répondre. N'écrivez ni votre nom, ni vos coordonnées, ni le nom d'un défunt ou d'un proche. Le commentaire est effacé au plus tard 3 mois après l'envoi. », lien « En savoir plus », compteur « 0/500 ». Clavier sans apprentissage, pas de brouillon gardé.
  3. Quatre boutons qui **envoient** : « Une information est fausse » (`WRONG_INFO`), « Ce lieu est fermé » (`CLOSED`), « Le contact est faux » (`WRONG_CONTACT`), « Autre chose » (`OTHER`).
- **États** : envoyé → « Merci. Votre signalement est envoyé. Pour être rappelé, écrivez à <contact de l'équipe>. » ; 429 → « Trop de signalements en ce moment. Réessayez dans 2 minutes, ou écrivez à <teamContact.email>. » ; hors ligne → « Pas de connexion : le signalement n'est pas envoyé. » (pas de file d'attente qui garderait le commentaire).
- **Données** : `POST /api/v1/reports` (`organizationId` ou `cemeteryKey`, `type`, `comment`) ; 201 `{ id, status, createdAt }` ; 429 `teamContact`, `Retry-After`.
- **A11y / RTL** : boutons de 56 dp, pleine largeur.

#### M-16 · Annonces (flux) — V1

- **But** : voir les prières à venir d'une zone, sans compte, sans nom (C3, C4, N5, R3).
- **Contenu** :
  1. Titre « Annonces de janaza » ; puce de zone « Molenbeek-Saint-Jean · 5 km » + « Modifier » (→ M-17).
  2. Liste groupée par jour : « Aujourd'hui », « Demain », « jeudi 3 décembre ». Carte d'annonce (C-13) : formule (« Un frère de la communauté »), « Prière après Dhuhr · vers 13:30 », mosquée, commune, distance ; boutons « Ajouter à mon agenda » et « Itinéraire ».
  3. Pied : carte « Recevoir les annonces de cette zone » (→ M-20) ; abonné : « Gérer mes abonnements » (→ M-22).
  4. Abonné : segment « Annonces reçues » avec les annonces qui lui ont été diffusées (nom possible, M-18) — dépend du contrat M2-32 (Q5).
- **Jamais** : nom, lien court, compteur, réaction, commentaire, prière passée.
- **Actions** : ajouter à l'agenda (S-04) ; itinéraire ; ouvrir le détail (→ M-18, variante publique).
- **États** : aucune zone → état d'accueil : « Choisissez une zone pour voir les prières à venir. » + « Utiliser ma position » / « Choisir une commune » ; vide → « Aucune prière annoncée dans cette zone pour le moment. » (pas de « 0 ») ; hors ligne → dernière liste + « Hors ligne · liste de 02:41 », éléments retirés à `expiresAt` ; curseur refusé (400 `cursor`) → recharger la première page sans message ; erreur → « Les annonces ne se chargent pas. Réessayer. »
- **Données** : `GET /api/v1/announcements?commune=` ou `lat&lon&radiusKm` ou `organizationId`, `limit`, `cursor` → `data[]` : `gender`, `mosque` (`id`, `name`, `address`, `commune`, `location`), `prayerDate`, `prayer`, `estimatedTime`, `expiresAt`, `distanceM` ; `pagination.nextCursor`. Aucun identifiant d'annonce.
- **A11y / RTL** : carte annoncée « Prière de janaza, jeudi 3 décembre, après Dhuhr, vers 13:30, Mosquée Fictif Exemple » ; heure LTR ; noms de mosquée isolés.

#### M-17 · Choisir la zone (feuille) — V1

- **Contenu** : trois onglets : « Commune » (19 communes, noms FR et NL, recherche), « Ma position » (rayon en puces 2, 5, 10, 20 km ; « Votre position reste sur le téléphone. »), « Une mosquée » (liste de l'annuaire) ; « Afficher » (principal).
- **Données** : `GET /api/v1/communes?region=BRUSSELS` ; copie locale des mosquées. Zone gardée sur le téléphone.

#### M-18 · Détail d'une annonce — V1

- **But** : où et quand aller, avec le nom seulement s'il est consenti et avant sa fin d'affichage (C1, C4, N5, ADR 0004 point 5).
- **Contenu** :
  1. Surtitre « Prière de janaza ».
  2. Ligne du défunt : nom consenti (variante abonnée, avant `nameVisibleUntil`) **ou** formule selon `gender`.
  3. Date (`headlineMedium`) « Jeudi 3 décembre » ; « Après Dhuhr · vers 13:30 » (heure absente → « Heure : après la prière de Dhuhr »).
  4. Lieu de prière : mosquée, adresse, « Itinéraire ».
  5. Inhumation : « Cimetière Fictif d'exemple » / « Rapatriement : Maroc » / « Lieu d'inhumation non communiqué ».
  6. « Langue de la cérémonie : arabe » (si donnée).
  7. « Informations mises à jour » si corrigée.
  8. Actions : « Ajouter à mon agenda » (principal, S-04) ; « Itinéraire » ; « Partager » (Q6) ; « Signaler » (→ M-19).
  9. Pied : « Annonce publiée par une organisation vérifiée par Janaza. Elle sera effacée le 10 décembre 2026. »
- **Variante publique** (ouverte depuis le flux) : points 1 à 4 et 8 seulement, formule obligatoire (pas de route publique pour le reste).
- **Jamais** : nom après `nameVisibleUntil` (même hors ligne, même si la tâche d'effacement est en retard), cause, âge, photo, compteur, commentaire.
- **États** : retirée (404/410) → « Cette annonce a été retirée. » puis effacement du cache ; expirée → « Cette annonce n'est plus disponible. » ; nom masqué → formule, sans message ; hors ligne → version en cache + « Hors ligne · version de 02:41 » ; jour de prière passé → bandeau neutre « Cette prière a eu lieu le 3 décembre. »
- **Données** : variante abonnée : réponse de `POST /api/v1/me/deliveries/{announcementId}/receipt` (M2-32, contrat à écrire ; attendu : champs de la vue de page M2-21 : `deceasedName`, `gender`, `mosque`, `prayerDate`, `prayer`, `estimatedTime`, `burial`, `ceremonyLanguage`, `nameVisibleUntil`, `expiresAt`, `corrected`). Variante publique : élément du flux.
- **A11y / RTL** : nom en alphabet latin isolé dans une UI arabe ; TalkBack lit la date en entier.

#### M-19 · Signaler une annonce — V1 à confirmer

- **But** : les recours de la page publique, dans l'app (C6, ADR 0005 point 3).
- **Contenu** : deux boutons expliqués en une phrase chacun : « Le nom a été publié sans l'accord de la famille » (seulement si un nom est affiché ; « Le nom est masqué tout de suite et définitivement. L'annonce reste en ligne, sans nom. » ; aucun champ de commentaire) ; « Demander le retrait » (« L'équipe vérifie et retire l'annonce si besoin, en moins d'une heure en journée. » ; commentaire facultatif). Après l'envoi : contact de l'équipe.
- **Dépend de** : la présence de l'identifiant court dans la réponse d'abonné (`announcementShortId` exigé par `POST /api/v1/reports`) et d'une tâche au calendrier (Q6). Sinon, l'app renvoie vers la page web W-01.
- **Données** : `POST /api/v1/reports` (`announcementShortId`, `type` `NAME_WITHOUT_CONSENT` ou `WITHDRAWAL_REQUEST`, `comment`).

#### M-20 · Avant de créer un compte (information et consentement) — V1

- **But** : informer et recueillir le consentement explicite de l'article 9 avant toute connexion (D1, N8, ADR 0003 point 9, ADR 0007 point 6).
- **Contenu** :
  1. Titre « Recevoir les annonces de janaza ».
  2. Ce qui est enregistré (liste courte) : zones et mosquées suivies, langue, heures silencieuses, email ; « Votre email et votre connexion sont gérés par Google (Firebase), aux États-Unis. »
  3. Ce que cela révèle : « Suivre une mosquée peut laisser deviner votre religion. Ces informations servent seulement à vous envoyer les annonces. »
  4. Email de secours : « Activé par défaut : si une notification n'arrive pas, un email sans nom ni mosquée. Vous pouvez le couper à tout moment. »
  5. Suppression : « Supprimez votre compte en un tap. Sans activité pendant 12 mois, il est supprimé. »
  6. Case **décochée** : « J'accepte que Janaza enregistre les zones et les mosquées que je suis pour m'envoyer les annonces. » (texte versionné, L-01).
  7. « Continuer » (désactivé tant que la case n'est pas cochée, avec la raison) ; « Pas maintenant ».
- **Jamais** : appel vers Firebase avant cet écran ; case précochée.
- **Données** : `consent_version` (local puis envoyé à la création du compte, M2-31).

#### M-21 · Connexion — V1

- **Contenu** : « Continuer avec Google » ; « Recevoir un lien par email » → champ email → « Envoyer le lien » → état « Lien envoyé à s•••@exemple.invalid. Ouvrez-le sur ce téléphone. » + « Renvoyer » ; retour du lien → création du compte → M-25.
- **États** : lien expiré ou déjà utilisé → « Ce lien ne marche plus. Demandez-en un nouveau. » ; hors ligne → bouton désactivé avec raison ; erreur Google → message générique sans détail technique.
- **Données** : Firebase Auth ; `GET /api/v1/me` (création) ; consentement d'abonné (M2-31).

#### M-22 · Mes abonnements — V1

- **But** : voir et gérer ce que l'on suit (C3, D1, D3).
- **Contenu** : liste : zone (« Molenbeek-Saint-Jean · dans un rayon de 5 km ») ou organisation (« Mosquée Fictif Exemple ») ; pour chacune, canal « Notification » / « Email » (D3) et « Ne plus suivre » ; « Suivre une zone ou une mosquée » (→ M-23) ; bandeau si les notifications sont coupées (→ M-25) ; lien « Préférences de notification » (→ M-24).
- **Jamais** : nombre d'abonnés d'une mosquée, suggestions.
- **États** : vide → « Vous ne suivez encore aucune zone ni mosquée. » + bouton ; limite atteinte → « Vous suivez 20 zones ou organisations, le maximum. » ; hors ligne → lecture seule ; erreur → réessayer.
- **Données** : API M2-31 (contrat à écrire) : `subscription` (`kind` `ZONE`/`ORGANIZATION`, `communeNis`, `radiusM`, `organizationId`, `channel`).

#### M-23 · Suivre une zone ou une mosquée — V1

- **Contenu** : choix « Une zone » (commune + rayon : « Dans la commune », 2, 5, 10, 20 km ; mesuré depuis le lieu de prière) ou « Une mosquée ou une pompe funèbre » (liste de l'annuaire) ; canal (« Notification » par défaut, « Email ») ; « Suivre ».
- **Données** : `POST` d'abonnement (M2-31) ; `radiusM` de 0 à 20 000.

#### M-24 · Préférences de notification — V1

- **Contenu** : « Langue des notifications » (FR, NL, AR, TR ; proposition : suit la langue de l'app, Q10) ; « Heures silencieuses » (début, fin) + « Les annonces arrivent quand même, sans son ni vibration : une prière après Fajr ne peut pas attendre le matin. » ; « Email de secours » (interrupteur, activé par défaut) + « Si une notification n'arrive pas en 2 minutes, un email sans nom ni mosquée. »
- **Données** : `account.language`, `quiet_start`, `quiet_end`, `email_fallback` (M2-31).

#### M-25 · Autoriser les notifications — V1

- **Contenu** (avant la demande système d'Android 13+) : « Autoriser les notifications pour recevoir les annonces que vous suivez. Aucune autre notification. » ; « Autoriser » → dialogue système ; « Plus tard ».
- **États** : refusé → M-22 affiche « Les notifications sont coupées. » + « Ouvrir les réglages » ; si email de secours actif : « Vous recevrez les annonces par email. »
- **Données** : enregistrement de l'appareil (M2-32) seulement après le consentement et l'autorisation.

#### M-26 · Mon compte — V1

- **Contenu** : « Connecté avec Google » ou l'email ; « Mes données » (ce qui est enregistré : langue, heures silencieuses, abonnements, email de secours) ; « Se déconnecter » ; « Supprimer mon compte » (contour `error`) → confirmation : « Vos abonnements et votre compte sont supprimés, chez nous et chez Google. Vos étapes restent sur ce téléphone. » + « Supprimer ».
- **États** : suppression hors ligne → refusée avec raison ; succès → retour à M-16 sans compte.
- **Données** : `GET /api/v1/me` ; `DELETE /api/v1/me` (M2-31) ; puis `deleteToken`, déconnexion, effacement local.
- **Note** : N9 dit « en un tap » ; la confirmation ajoute un tap (Q13).

#### M-27 · Plus (réglages) — V1

- **Contenu** (groupes) :
  1. « Langue de l'app » (→ M-01).
  2. « Affichage » : thème (Q8), taille du texte (proposition : renvoi vers le réglage d'Android, Q7).
  3. « Annonces » : « Mes abonnements » (→ M-22) ou « Recevoir les annonces » (→ M-20) ; « Préférences de notification » (→ M-24) ; « Mon compte » (→ M-26).
  4. « Hors ligne » : « Étapes et annuaire à jour du 2 novembre 2026 » + « Mettre à jour maintenant ».
  5. « Mesure d'usage anonyme » (→ M-28), état « Désactivée » par défaut.
  6. « À propos et charte de neutralité » (→ M-29) ; « Confidentialité et conditions » (→ M-30) ; « Contacter l'équipe » (email) ; version de l'app.
- **Jamais** : « Noter l'app », partage promotionnel, offre.

#### M-28 · Mesure d'usage anonyme (accord) — V1

- **But** : compter les checklists commencées et terminées seulement avec l'accord explicite (F4, ADR 0003, décision du 2026-10-28).
- **Contenu** : « Nous aider à montrer que l'outil sert » ; ce qui est envoyé : « Une fois par jour au plus : la situation (par exemple Bruxelles, inhumation) et le nombre d'étapes commencées ou terminées. Ni compte, ni téléphone, ni heure. » ; case **décochée** « J'accepte cette mesure anonyme » ; « Enregistrer » ; « Vous pouvez la retirer ici à tout moment. »
- **Jamais** : sur le premier écran ; relance après un refus.
- **Données** : accord local versionné ; envoi des agrégats (contrat à écrire).

#### M-29 · À propos et charte de neutralité — V1

- **Contenu** : mission en deux phrases ; charte (L-01, à rédiger) : aucune fédération ni rite privilégié, sources officielles citées, publishers vérifiés, rien n'est vendu ; « Les questions de rite relèvent de votre mosquée. » ; partenaires relecteurs nommés seulement avec leur accord ; contact de l'équipe.
- **Jamais** : logo de fédération, imagerie religieuse, appel aux dons (hors V1).

#### M-30 · Confidentialité, conditions et sources — V1

- **Contenu** : politique de confidentialité (FR, NL, AR, TR, L-01) ; conditions d'utilisation ; « Sources officielles » (liste des sources citées) ; licences (OpenStreetMap, polices).
- **États** : textes servis dans l'app (lisibles hors ligne).

#### M-31 · Première ouverture sans réseau — V1

- **But** : dire honnêtement que le premier chargement exige internet (N4).
- **Contenu** : « Pas de connexion » ; « Janaza a besoin d'internet une première fois pour télécharger les étapes et l'annuaire. Ensuite, tout marche sans réseau. » ; « Réessayer » (principal) ; bouton d'appel « 112 — urgences » (Q3).
- **Données** : aucune. À reconsidérer si le contenu est embarqué dans l'APK (Q3).

---

### 8.2 Portail publisher (P) — Angular, mobile d'abord, FR/NL/AR/TR, RTL

#### P-01 · Connexion — V1

- **Contenu** : nom du service ; « Continuer avec Google » ; « Recevoir un lien par email » (champ, envoi, état « Lien envoyé ») ; lien « Vous n'avez pas encore d'accès ? Contactez l'équipe Janaza. »
- **États** : lien expiré ; compte sans rôle → P-02 ; publisher actif → P-03.
- **Données** : Firebase Auth ; `GET /api/v1/me` (`publishers[]`, `isAdmin`).

#### P-02 · Notice et code d'invitation — V1

- **But** : informer avant la saisie du code, puis rattacher le compte (D2, M2-15, revue privacy 5.1).
- **Contenu** : notice d'information (brouillon de la spec M2-15, section 2.2, à valider en L-01), non une case de consentement ; champ « Code d'invitation » au format `XXXX-XXXX-XXXX` (tirets et espaces ignorés, I/L lus 1, O lu 0, police à chasse fixe, `autocomplete="off"`) ; « Valider » ; aide « L'équipe vous lit ce code pendant l'appel de vérification. Il est valable 72 heures. »
- **États** : 400 → « Code invalide ou expiré. Demandez un nouveau code à l'équipe. » (même message dans tous les cas) ; 409 → « Ce compte publie déjà pour cette organisation. » ; 429 → « Trop d'essais. Réessayez dans 15 minutes. »
- **Données** : `POST /api/v1/me/invitation` (`code`) → corps de `GET /me`.

#### P-03 · Accueil du portail — V1

- **Contenu** : organisation (sélecteur si plusieurs) ; bouton principal « Publier une annonce » (bas d'écran sur mobile) ; « Prochaines prières » (annonces publiées à venir de l'organisation, 3 au plus) ; notifications non lues (→ P-11) ; liens « Journal » (→ P-10), « Mon compte » (→ P-12).
- **États** : publisher sans `trustedAt` → bandeau « Votre accès n'est pas encore confirmé. Faites l'annonce d'essai avec l'équipe Janaza. » + « Faire l'annonce d'essai » (→ P-13), « Publier » désactivé avec la raison ; vérification échue (`expiresAt` passé) → « Votre accès a expiré le … Contactez l'équipe. »
- **Données** : `GET /api/v1/me` ; `GET /api/v1/publisher/announcements?organizationId=&limit=3` ; `GET /api/v1/publisher/notifications?unread=true`.

#### P-04 · Publier une annonce (formulaire) — V1

- **But** : publier en moins de 60 secondes depuis un téléphone, anonyme par défaut (C1, C2, E1, critère V1).
- **Contenu** (une seule page, valeurs par défaut pour aller vite) :
  1. « Organisation » (présélectionnée s'il n'y en a qu'une).
  2. « Mosquée de la prière » : la mosquée elle-même si l'organisation est une mosquée ; sinon recherche dans la liste des mosquées.
  3. « Date » : puces « Aujourd'hui », « Demain », « Autre date » (calendrier limité aux 10 jours).
  4. « Après quelle prière ? » : puces Fajr, Dhuhr, Jumu'a (seulement le vendredi), Asr, Maghrib, Isha (libellés à valider, Q17).
  5. « Heure estimée (facultatif) » : `HH:MM`.
  6. « Formule affichée » (obligatoire) : « Un frère de la communauté » / « Une sœur de la communauté ».
  7. « Inhumation » : « Pas encore connue » (défaut), « Cimetière » (liste des cimetières existants), « Rapatriement » (pays).
  8. « Langue de la cérémonie (facultatif) ».
  9. Case **décochée** de consentement au nom, texte versionné (ADR 0003 point 4, à relire en L-01) : « La famille accepte que le nom soit affiché dans l'app Janaza et sur la page web de l'annonce, ouverte à toute personne qui a le lien, jusqu'au lendemain de la prière. Il n'apparaît ni dans les notifications ni dans les emails. J'ai obtenu cet accord d'un proche. »
  10. Champ du nom, **visible seulement si la case est cochée** : libellé « Prénom et nom, rien d'autre » ; aide « Ni âge, ni cause du décès, ni nom d'un proche. Le nom ne pourra plus être ajouté après la publication. » ; `autocomplete="off"`, `spellcheck="false"`.
  11. Bouton principal « Vérifier l'annonce » (→ P-05).
- **Jamais** : champ libre en dehors du nom ; photo ; date de naissance ; brouillon enregistré (pas d'état brouillon en V1).
- **États** : erreurs 400 groupées, chacune sous son champ, sans recopier la valeur (« La date doit être dans les 10 prochains jours », « Jumu'a seulement le vendredi », « Le nom : de 2 à 80 lettres, sans chiffre ») ; 403 `publisher-not-confirmed` → bandeau de P-03 ; 413/415 → erreur générique ; hors ligne → bouton désactivé avec raison, saisie gardée en mémoire seulement.
- **Données** : corps de `POST /api/v1/publisher/announcements` : `organizationId`, `mosqueId`, `prayerDate`, `prayer`, `estimatedTime`, `gender`, `burial` (`kind`, `cemeteryKey`, `country`), `ceremonyLanguage`, `consentName`, `consentTextVersion`, `deceasedName`. Listes : `GET /api/v1/organizations?type=MOSQUE`, `GET /api/v1/cemeteries`.
- **A11y / RTL** : puces de 48 px ; erreurs reliées aux champs (`aria-describedby`) ; ordre logique ; propriétés CSS logiques ; nom saisi en direction automatique (`dir="auto"`).
- **Tempo cible** (annonce anonyme, mosquée qui publie pour elle-même) : Aujourd'hui → Dhuhr → formule → Vérifier → Publier : 5 taps.

#### P-05 · Vérifier avant de publier — V1

- **Contenu** : deux aperçus côte à côte (empilés sur mobile) : « Ce que verront les fidèles » (rendu de la page W-01 avec le nom ou la formule) ; « La notification » (S-01 : « Prière de janaza — Mosquée Fictif Exemple, après Dhuhr », date ; mention « La notification ne montre jamais le nom »). Rappel « Le nom sera affiché jusqu'au vendredi 4 décembre, puis effacé. L'annonce sera effacée le 10 décembre. » ; « Publier » (principal) ; « Modifier ».
- **Données** : calcul local de l'aperçu à partir du formulaire ; échéances renvoyées par l'API après publication (`nameVisibleUntil`, `expiresAt`). Proposition : réutiliser le mode essai comme aperçu serveur est exclu (il pose `test_announcement_at`).

#### P-06 · Annonce publiée : liens à transmettre — V1

- **But** : partager la page et remettre le lien de retrait à la famille, affiché une seule fois (C3, C6, ADR 0003 R7).
- **Contenu** :
  1. « Annonce publiée » ; résumé (mosquée, date, prière).
  2. « Lien de l'annonce » : URL publique, « Copier », « Partager sur WhatsApp » (texte S-05, sans nom).
  3. Bloc encadré `warning` : « Lien de retrait pour la famille » ; URL ; « Copier » ; « Ce lien permet à la famille de retirer l'annonce. Remettez-le à un proche seulement. Il ne sera plus affiché : vous pourrez en créer un nouveau, l'ancien ne marchera plus. »
  4. « Terminé » ; en quittant sans avoir copié le lien de retrait : confirmation « Le lien de retrait ne sera plus affiché. Quitter quand même ? ».
- **Jamais** : nom dans le texte de partage, lien de retrait dans le texte de partage public.
- **Données** : réponse 201 : `announcement` (vue publisher), `publicUrl`, `withdrawalUrl`. Le portail ne garde pas `withdrawalUrl` (ni stockage local, ni trace).

#### P-07 · Détail d'une annonce (journal) — V1

- **Contenu** : statut (« Publiée », « Retirée par vous / par l'équipe / par un proche », « Expirée ») ; ligne du défunt (nom jusqu'au lendemain de la prière, puis « Nom effacé le … » ; ou « Anonyme ») ; mosquée, date, prière, heure, inhumation, langue ; « Publiée le … », « Corrigée le … », « Relue par l'équipe le … » ; « Lien de l'annonce » (copier) ; actions si publiée et vivante : « Corriger ou reporter » (→ P-08), « Masquer le nom » (si nom), « Nouveau lien de retrait », « Retirer l'annonce », « Republier avec une autre date » (P-09).
- **États** : ligne purgée → « Détails effacés le 10 décembre 2026 » (date, prière, mosquée, type d'inhumation, statut seulement) ; 404 → « Annonce introuvable. »
- **Données** : `GET /api/v1/publisher/announcements/{id}` → vue publisher (`id`, `shortId`, `status`, `organization`, `mosque`, `prayerDate`, `prayer`, `estimatedTime`, `gender`, `burial`, `ceremonyLanguage`, `consentName`, `deceasedName`, `nameVisibleUntil`, `expiresAt`, `createdAt`, `publishedAt`, `correctedAt`, `reviewedAt`, `withdrawnAt`, `withdrawnBy`). Jamais `withdrawalUrl`.

#### P-08 · Corriger ou reporter — V1

- **Contenu** : champs modifiables : date (report **seulement vers plus tard**, au plus création + 10 jours, tant que le jour de la prière n'est pas fini), prière, heure estimée (effaçable), mosquée, inhumation, langue (effaçable), formule, orthographe du nom (seulement si un nom est encore affiché). Aide sous la date : « Pour avancer la date, retirez l'annonce et publiez-en une nouvelle. » Aide sous le nom : « Seule l'orthographe peut être corrigée. » Avant d'enregistrer : « Les abonnés recevront une notification de mise à jour. » (report : toujours ; correction : la première seulement ; orthographe : jamais).
- **États** : 409 « Cette annonce n'est plus publiée. » ; 400 par champ.
- **Données** : `PATCH /api/v1/publisher/announcements/{id}` (`prayerDate`, `prayer`, `estimatedTime`, `mosqueId`, `burial`, `ceremonyLanguage`, `gender`, `deceasedName`).

#### P-09 · Confirmations (dialogues) — V1

- **Masquer le nom** : « Le nom sera effacé tout de suite et ne pourra pas revenir. » → `POST …/{id}/anonymisation`.
- **Retirer l'annonce** : « La page affichera « Cette annonce a été retirée ». C'est définitif. » → `POST …/{id}/withdrawal`.
- **Nouveau lien de retrait** : « L'ancien lien donné à la famille ne marchera plus. » → `POST …/{id}/withdrawal-link`, puis affichage unique du nouveau lien (bloc de P-06).
- **Republier avec une autre date** : « L'annonce actuelle sera retirée, puis une nouvelle sera publiée. Les abonnés recevront deux notifications. » → retrait puis P-04 prérempli (M2-25, Q18).
- Bouton de confirmation en contour `error` ; « Annuler » en premier dans l'ordre de focus.

#### P-10 · Journal privé — V1

- **But** : retrouver ses annonces pendant 12 mois, sans nom après le lendemain de la prière (C5).
- **Contenu** : filtres « Organisation », « Statut » ; liste par date de prière décroissante : date, prière, mosquée, statut, nom ou formule tant qu'il est visible ; mention « Les annonces sont effacées 7 jours après la prière. Ce journal garde, sans nom, la date, la prière et la mosquée pendant 12 mois. »
- **États** : vide → « Aucune annonce publiée. » ; chargement → lignes squelette.
- **Données** : `GET /api/v1/publisher/announcements?organizationId=&status=&limit=&cursor=`.

#### P-11 · Notifications — V1

- **Contenu** : liste : « Annonce retirée par un proche », « Annonce retirée par l'équipe », « Nom masqué à la suite d'un signalement », « Nom masqué par l'équipe » ; chacune avec mosquée, date, prière, statut, lien vers P-07 ; « Marquer comme lu ».
- **Jamais** : nom, commentaire de signalement.
- **Données** : `GET /api/v1/publisher/notifications?unread=` (`id`, `kind`, `createdAt`, `readAt`, `announcement`) ; `POST …/{id}/read`.

#### P-12 · Mon compte — V1

- **Contenu** : organisations (nom, type) ; « Personne de référence : Fictif Référent, +32 000 00 00 01 » (visible par elle seule) ; « Accès confirmé le … », « Accès valable jusqu'au … » ; langue du portail ; « Se déconnecter » ; « Supprimer mon compte » (→ P-14).
- **Données** : `GET /api/v1/me` (`publishers[]` : `organization`, `referenceName`, `referencePhone`, `testAnnouncementAt`, `trustedAt`, `expiresAt`).

#### P-13 · Annonce d'essai (mode essai, avec l'équipe) — V1

- **But** : la première annonce relue, faite pendant l'appel de vérification, sans rien publier (E1, ADR 0003 point 5).
- **Contenu** : bandeau permanent « Mode essai : rien ne sera publié ni envoyé. » ; formulaire de P-04 à l'identique ; le nom, s'il est donné, doit commencer par « Fictif » ; « Faire l'essai » → aperçus de P-05 (page et notification) ; « Essai enregistré à 10:12. L'équipe peut maintenant confirmer votre accès. »
- **Données** : `POST /api/v1/publisher/announcements/test` → `testAnnouncementAt`, `page`, `notification`.

#### P-14 · Supprimer mon compte (page web) — V1

- **But** : page de suppression exigée par Google Play, servie avec le portail, pour abonnés et publishers (N9, ADR 0007 point 6).
- **Contenu** : connexion si besoin ; « Supprimer mon compte Janaza » ; ce qui est supprimé (compte, abonnements, appareils, chez Janaza et chez Google) ; pour un publisher : « Votre accès de publication prend fin. Les annonces déjà publiées restent jusqu'à leur effacement. » ; « Supprimer » (contour `error`) ; confirmation.
- **Données** : `DELETE /api/v1/me` (M2-31).

---

### 8.3 Admin (A) — Angular, bureau, usage interne

#### A-01 · Connexion de l'équipe — V1

- **Contenu** : « Continuer avec Google » (validation en deux étapes exigée sur le compte Google) ; refus sans `isAdmin` → « Accès réservé à l'équipe. »
- **Données** : `GET /api/v1/me` (`isAdmin`).

#### A-02 · Tableau de bord — V1 (M2-36)

- **Contenu** : tuiles : annonces publiées (semaine, mois) ; diffusion (part des accusés en moins de 2 min, emails de repli) ; abonnés par zone et par mosquée (agrégats, jamais de liste de personnes) ; checklists commencées et terminées (seulement avec accord, par semaine) ; fiches à revérifier (plus de 90 jours) ; règles de plus de 180 jours ; état du dernier import de contenu ; file de signalements en attente (âge du plus ancien).
- **Jamais** : qui suit quoi ; nom de défunt.
- **Données** : contrat M2-36 à écrire ; `content_import`.

#### A-03 · Annonces : relecture a posteriori et recherche — V1

- **Contenu** : onglets « À relire » (`reviewed=false`) / « Toutes » ; recherche par identifiant court, ou par mosquée et date (jamais par nom) ; tableau : date de prière, prière, mosquée, organisation, statut, publiée le, corrigée le ; **pas de colonne nom** (proposition : le nom n'apparaît qu'en A-04).
- **Données** : `GET /api/v1/admin/announcements?reviewed=&status=&shortId=&mosqueId=&prayerDate=&limit=&cursor=`.

#### A-04 · Annonce : détail et actions de l'équipe — V1

- **Contenu** : vue complète (nom jusqu'au lendemain de la prière, publisher, organisation) ; signalements liés ; actions : « Marquer comme relue » (principal), « Corriger » (formulaire de P-08), « Masquer le nom », « Retirer » (dialogues de P-09) ; lien vers la page publique.
- **États** : 409 si purgée ou retirée.
- **Données** : `GET /api/v1/admin/announcements/{id}` ; `POST …/{id}/review` ; `PATCH …/{id}` ; `POST …/{id}/anonymisation` ; `POST …/{id}/withdrawal`.

#### A-05 · Signalements — V1

- **Contenu** : deux files, **annonces d'abord** (P12), puis fiches ; demandes de retrait en tête avec leur âge (« depuis 25 min », objectif N9 : moins d'une heure en journée) ; ligne : type, cible (mosquée et date, ou fiche), commentaire (équipe seulement), créé le, échéance ; actions « Accepter », « Rejeter », « Effacer le commentaire », « Ouvrir la cible » (→ A-04, A-08 ou fiche de contenu).
- **Jamais** : nom de défunt dans la liste ; recopie du commentaire ailleurs.
- **Données** : `GET /api/v1/admin/reports?status=PENDING&target=` ; `POST …/{id}/decision` ; `DELETE …/{id}/comment`.

#### A-06 · Notifications de l'équipe — V1

- **Contenu** : retraits par un proche, noms masqués, signalements d'annonce ; lien vers A-04 ou A-05 ; « Marquer comme lu ».
- **Données** : `GET /api/v1/admin/notifications` ; `POST …/{id}/read`.

#### A-07 · Mosquées et pompes funèbres : liste — V1 (M2-27)

- **Contenu** : tableau : nom, type, commune, vérifiée le, badge « À revérifier » (> 90 jours, E2), « Retirée » ; filtres ; « Ajouter une fiche ».
- **Données** : API admin M2-27b (contrat à écrire).

#### A-08 · Fiche mosquée ou pompe funèbre : édition et vérification — V1

- **Contenu** : nom (FR, NL officiel), type, adresse, commune, position (épingle sur carte), langues, téléphones (numéro, libellé, horaires, 24 h/24), email, site, garde 24/7, salle de lavage, services, pays de rapatriement, zones couvertes ; « Marquer comme vérifiée aujourd'hui » (pose `verified_at`, `verified_by`) ; « Retirer la fiche ».
- **Jamais** : contact personnel non confirmé public, avis, prix.
- **Données** : M2-27b (`verified_at`, `verified_by` jamais renvoyé au public).

#### A-09 · Contenu importé (lecture seule) — V1 (M2-28)

- **Contenu** : checklists (région × destination, révision, statut, relecteurs, date de relecture, plus ancienne vérification) ; cimetières, consulats, autorités (clé, vérifiée le, à revérifier) ; état des imports (date, résultat, fichiers modifiés) ; rappel « Modifier le contenu : pull request dans `/content`. »
- **Données** : `content_import` ; routes publiques de lecture.

#### A-10 · Publishers : liste — V1

- **Contenu** : tableau : organisation, statut (Invité, Invitation expirée, Rattaché, Confirmé, Révoqué, Vérification expirée, Compte supprimé, Purgé), vérifié le, expire le ; « Vérifier un publisher » (→ A-11).
- **Données** : `GET /api/v1/admin/publishers?organizationId=&limit=&cursor=`.

#### A-11 · Vérifier un publisher (pendant l'appel) — V1

- **But** : mener la vérification D2 et E1 en une séquence (M2-15, M2-17).
- **Contenu** (étapes numérotées, état visible) :
  1. Organisation ; personne de référence (nom, téléphone E.164) ; méthode (appel, document, visite) ; référence publique (BCE ou Moniteur, 10 chiffres) ; rappel « Jamais de pièce d'identité. » ; « Créer ».
  2. Code d'invitation affiché **une fois**, grand, à chasse fixe, groupé `XXXX-XXXX-XXXX`, « À lire à la personne. Il n'est gardé nulle part. », expiration.
  3. « En attente du rattachement » → « Rattaché » (rafraîchir).
  4. « En attente de l'annonce d'essai » → « Essai fait à 10:12 ».
  5. « Confirmer le publisher » (pose `trusted_at`).
- **États** : 409 « L'annonce d'essai n'a pas été faite par le compte rattaché » ; code expiré → « Nouveau code ».
- **Données** : `POST /api/v1/admin/publishers` ; `GET …/{id}` ; `POST …/{id}/invitation` ; `POST …/{id}/trust`.

#### A-12 · Publisher : détail — V1

- **Contenu** : vue (`status`, `linked`, référence, méthode, numéro, vérifié le, essai, confirmé le, expire le, révoqué le) ; actions « Nouveau code », « Confirmer », « Corriger la personne de référence » (M2-27b), « Révoquer » (dialogue : « Les annonces publiées restent : retirez-les une à une si besoin. »).
- **Données** : `AdminPublisherView` ; `POST …/{id}/revocation` ; `PATCH …/{id}` (M2-27b).

---

### 8.4 Pages publiques (W) — Astro, FR/NL/AR/TR (`Accept-Language` ou `?lang=`), `dir="rtl"` en arabe

Communs : aucune ressource tierce (polices, dont l'arabe, servies par le VPS) ; pas de script sur les pages à jeton ; sélecteur de langue en haut ; pied : « Janaza — guide neutre des funérailles musulmanes en Belgique », liens charte et confidentialité.

#### W-01 · Page d'annonce `/{shortId}` (200) — V1

- **Contenu** : « Prière de janaza » ; nom consenti ou formule ; date (grand), « Après Dhuhr · vers 13:30 » ; mosquée, adresse, « Itinéraire » (lien `geo:` ou OpenStreetMap avec les seules coordonnées) ; inhumation ; langue de la cérémonie ; « Informations mises à jour » si corrigée ; boutons « Ajouter à mon agenda » (`.ics`, S-04) ; bloc « Un problème avec cette annonce ? » : « Le nom a été publié sans l'accord de la famille » (seulement si un nom est affiché ; « Le nom est masqué tout de suite. L'annonce reste en ligne, sans nom. ») et « Demander le retrait » (« L'équipe vérifie et retire l'annonce si besoin, en moins d'une heure en journée. ») ; pied « Cette annonce sera effacée le 10 décembre 2026. »
- **Jamais** : nom dans `<title>`, `description`, Open Graph, données structurées ; commentaire, réaction, compteur ; UUID.
- **Variante robot** : formule à la place du nom.
- **En-têtes** : `noindex, nofollow, noarchive`, `no-store`, `no-referrer`, CSP stricte.
- **Données** : `GET /api/v1/internal/announcements/{shortId}` : `deceasedName`, `gender`, `mosque` (`name`, `address`, `location`), `prayerDate`, `prayer`, `estimatedTime`, `burial`, `ceremonyLanguage`, `nameVisibleUntil`, `expiresAt`, `corrected` (booléen, changement M3 de la revue privacy).
- **A11y / RTL** : corps 1,25 rem, AAA ; boutons 48 px ; nom latin en `<bdi>` ; heure en `dir="ltr"`.

#### W-02 · Annonce retirée (410) — V1

- **Contenu** : « Cette annonce a été retirée. » Rien d'autre (ni mosquée ni date).

#### W-03 · Page indisponible (404 commun) — V1

- **Contenu** : « Cette annonce n'est plus disponible. » ; même page pour une annonce expirée, un brouillon, un identifiant inconnu, et tout jeton inconnu (`/retrait`, `/partage`, `/desinscription`) ; sur `/retrait/…` : contact de l'équipe et chemin « Signaler » (revue M2-23).

#### W-04 · Masquer le nom — V1

- **Contenu** : confirmation avant envoi (`POST`) : « Masquer le nom ? Le nom est effacé tout de suite et définitivement. L'annonce reste en ligne, sans nom. Le publisher et l'équipe sont prévenus. » ; pas de champ de commentaire ; « Masquer le nom » ; résultat : « Le nom est masqué. Pour être rappelé, écrivez à <contact de l'équipe>. » ; 429 : délai et contact.
- **Données** : `POST /api/v1/reports` (`announcementShortId`, `type: NAME_WITHOUT_CONSENT`).

#### W-05 · Demander le retrait — V1

- **Contenu** : explication en une phrase ; commentaire facultatif (aide de M-15 adaptée, `spellcheck="false"`, `autocomplete="off"`, 500 caractères) ; « Envoyer la demande » ; résultat avec contact de l'équipe ; 429 avec délai (`Retry-After`) et `teamContact`.
- **Données** : `POST /api/v1/reports` (`announcementShortId`, `type: WITHDRAWAL_REQUEST`, `comment`).

#### W-06 · Lien de retrait de la famille `/retrait/{jeton}` — V1

- **Contenu** (`GET`, ne change rien) : « Retirer l'annonce de la prière » ; mosquée, adresse, date, prière, heure (sans nom ni formule) ; « Le retrait est définitif. L'organisation qui a publié et l'équipe Janaza sont prévenues. » ; « Retirer l'annonce » (`POST`, contour `error`). Après : « L'annonce est retirée. Sa page indique « Cette annonce a été retirée ». »
- **Données** : `POST /api/v1/internal/withdrawals/preview` (`mosque`, `prayerDate`, `prayer`, `estimatedTime`) ; `POST /api/v1/internal/withdrawals`.

#### W-07 · Page cimetière `/fr/cimetieres/{key}` — V1

- **Contenu** : le contenu de M-13 (conditions, places si publiées, contacts, sources, « Vérifié le », avertissement 180 jours) ; « Itinéraire » (lien sortant, pas de carte intégrée) ; « Trouver les autres lieux dans l'app Janaza » (lien Play Store sans `referrer`).
- **Jamais** : annonce liée, donnée personnelle.
- **Données** : YAML de `/content/directory/cemeteries` au build (pas d'appel API).
- **Signalement** : pas de route prévue depuis la page (Q19).

#### W-08 · Liste des cimetières — V1 à confirmer

- **Contenu** : cimetières de Bruxelles par commune, lien vers W-07. L'ADR 0005 prévoit une page par cimetière et le plan du site ; une page de liste n'est pas décrite (Q20).

#### W-09 · Partage de checklist sans l'app `/partage/{jeton}` — V1

- **Contenu** (sans script) : « Ce lien s'ouvre dans l'app Janaza. » ; « Installer Janaza » (Play Store, sans `referrer`) ; « Après l'installation, rouvrez le lien reçu. »
- **Jamais** : jeton ou clé transmis au Play Store ; contenu du partage (illisible pour le serveur). Vue navigateur : post-V1.

#### W-10 · Désinscription des emails `/desinscription/{jeton}` — V1

- **Contenu** (`GET` sans effet) : « Ne plus recevoir les emails de Janaza » ; bouton (`POST`) ; après : « C'est fait. Vous ne recevrez plus d'emails. Vous pouvez aussi supprimer votre compte. » (→ P-14).
- **Données** : route d'API de désinscription (M2-33, contrat à écrire).

#### W-11 · Service indisponible (503) — V1

- **Contenu** : « Le service est momentanément indisponible. Réessayez dans quelques minutes. » Sans détail technique.

---

### 8.5 Surfaces système (S)

#### S-01 · Notification d'annonce — V1 (M3-10)

- **Version privée** : titre « Prière de janaza — Mosquée Fictif Exemple, après Dhuhr » ; texte « Jeudi 3 décembre ». Tap → M-18.
- **Version publique (écran verrouillé)** : « Prière de janaza ».
- **Jamais** : nom, formule nominative, lien. Disparaît à la fin du jour de la prière (`setTimeoutAfter`).
- **Données** : message FCM data `{ "a": "<uuid>" }`, puis réponse de l'accusé de réception (`mosque.name`, `prayer`, `prayerDate`). Construite dans la langue du compte.

#### S-02 · Notification de mise à jour — V1

- Titre « Mise à jour — Prière de janaza — Mosquée Fictif Exemple, après Asr » ; texte « Nouvelle date : vendredi 4 décembre » (report) ou « Informations mises à jour » (correction). Même `collapse_key` : remplace S-01.

#### S-03 · Canaux et notifications silencieuses — V1

- Canaux Android : « Annonces de janaza » (son) ; « Annonces pendant les heures silencieuses » (sans son ni vibration). Notification silencieuse pour un message reçu après le jour de la prière (texte : Q21). Retrait ou masquage : aucune notification visible, la notification existante est retirée.

#### S-04 · Événement d'agenda — V1

- Titre « Janaza — Mosquée Fictif Exemple » ; date de prière ; heure estimée si connue, sinon journée entière avec la description « Après Dhuhr » ; lieu : adresse de la mosquée. **Jamais** : nom, identifiant court, lien, UUID ; `UID` aléatoire à chaque `.ics`. App : intention d'insertion d'agenda Android, même contenu.

#### S-05 · Texte de partage et aperçu de lien — V1

- Texte WhatsApp préparé par le portail : « Prière funéraire — Mosquée Fictif Exemple — jeudi 3 décembre, après Dhuhr. https://janaza.invalid/AbCdEfGhIj » ; aperçu (Open Graph) : titre « Prière funéraire — Mosquée Fictif Exemple », description « Jeudi 3 décembre 2026, après Dhuhr », sans image (proposition). Jamais le nom.

#### S-06 · Email de repli et canal email — V1 (M2-33)

- Objet « Nouvelle annonce de janaza » ; corps : « Une prière de janaza est annoncée le jeudi 3 décembre 2026, après Dhuhr, vers 13:30. Le lieu est indiqué sur la page : <lien court> » ; pied : « Vous recevez cet email parce que vous suivez des annonces dans l'app Janaza. » + « Ne plus recevoir ces emails » (→ W-10). En-têtes `List-Unsubscribe`. **Jamais** : nom du défunt, nom de la mosquée.

#### S-07 · Email de mise à jour — V1

- Objet « Mise à jour d'une annonce de janaza » ; nouvelle date ou prière ; lien court ; mêmes règles que S-06.

#### S-08 · Email d'inactivité — V1

- Objet « Votre compte Janaza sera supprimé dans 30 jours » ; « Sans activité depuis bientôt 12 mois, votre compte et vos abonnements seront supprimés le … » ; « Garder mon compte » (lien signé) ; désinscription.

#### S-09 · Emails et notifications internes (équipe, publisher) — V1 (M2-33)

- Exemples d'objet : « Annonce retirée par un proche — Mosquée Fictif Exemple, jeudi 3 décembre », « Nom masqué à la suite d'un signalement — … », « Nouveau signalement d'annonce — … ». Corps : mosquée, date, lien vers P-07 ou A-04/A-05. **Jamais** : nom, commentaire.

#### S-10 · Email de connexion (Firebase) — V1

- Modèle de Firebase pour le lien de connexion : objet et texte à personnaliser dans la mesure où Firebase le permet, dans les quatre langues ; sans logo tiers.

---

### 8.6 Carte de navigation

```mermaid
graph TD
  subgraph app["App Android"]
    M01[M-01 Langue] --> M02
    M02[M-02 Entrée 72 h] -->|Voir les étapes| M03[M-03 Vos étapes]
    M02 -->|Pas encore décidé| M07[M-07 Comparer]
    M07 -->|Voir les étapes| M03
    M03 --> M04[M-04 Étape]
    M04 --> M05[M-05 Qui appeler]
    M04 --> M06[M-06 Confier]
    M03 --> M08[M-08 Partager]
    LINK((lien de partage)) --> M09[M-09 Partage reçu] --> M03
    TAB2[Onglet Lieux] --> M10[M-10 Carte] <--> M11[M-11 Annuaire]
    M11 --> M12[M-12 Filtres]
    M10 --> M13[M-13 Cimetière]
    M11 --> M13
    M11 --> M14[M-14 Organisation]
    M05 --> M14
    M13 --> M15[M-15 Signaler]
    M14 --> M15
    TAB3[Onglet Annonces] --> M16[M-16 Flux] --> M17[M-17 Zone]
    M16 --> M18[M-18 Annonce]
    PUSH((S-01 notification)) --> M18
    M18 --> M19[M-19 Signaler annonce]
    M16 -->|Recevoir les annonces| M20[M-20 Consentement] --> M21[M-21 Connexion] --> M25[M-25 Notifications] --> M22[M-22 Abonnements]
    M14 -->|Suivre| M20
    M22 --> M23[M-23 Suivre]
    M22 --> M24[M-24 Préférences]
    TAB4[Onglet Plus] --> M27[M-27 Réglages]
    M27 --> M01
    M27 --> M26[M-26 Compte]
    M27 --> M28[M-28 Mesure d'usage]
    M27 --> M29[M-29 Charte]
    M27 --> M30[M-30 Confidentialité]
    OFF((1re ouverture hors ligne)) --> M31[M-31 Sans réseau] --> M02
  end
```

```mermaid
graph TD
  subgraph portail["Portail publisher"]
    P01[P-01 Connexion] --> P02[P-02 Code] --> P03[P-03 Accueil]
    P01 --> P03
    P03 -->|non confirmé| P13[P-13 Essai]
    P03 --> P04[P-04 Formulaire] --> P05[P-05 Vérifier] --> P06[P-06 Publiée]
    P03 --> P10[P-10 Journal] --> P07[P-07 Détail]
    P03 --> P11[P-11 Notifications] --> P07
    P07 --> P08[P-08 Corriger]
    P07 --> P09[P-09 Confirmations]
    P09 -->|republier| P04
    P03 --> P12[P-12 Compte] --> P14[P-14 Supprimer]
  end
  subgraph admin["Admin"]
    A01[A-01] --> A02[A-02 Tableau de bord]
    A02 --> A03[A-03 Annonces] --> A04[A-04 Détail]
    A02 --> A05[A-05 Signalements] --> A04
    A02 --> A06[A-06 Notifications]
    A02 --> A07[A-07 Fiches] --> A08[A-08 Fiche]
    A05 --> A08
    A02 --> A09[A-09 Contenu]
    A02 --> A10[A-10 Publishers] --> A11[A-11 Vérifier] --> A12[A-12 Publisher]
  end
  subgraph web["Pages publiques"]
    S05((S-05 WhatsApp)) --> W01[W-01 Annonce]
    S06((S-06 email)) --> W01
    W01 --> W04[W-04 Masquer le nom]
    W01 --> W05[W-05 Demander le retrait]
    W01 -. retirée .-> W02[W-02 410]
    W01 -. expirée .-> W03[W-03 404]
    P06 -. lien de retrait .-> W06[W-06 retrait]
    M08x[M-08 Partager] -. lien sans app .-> W09[W-09 partage]
    S06 --> W10[W-10 désinscription] --> P14
    W08[W-08 Liste] --> W07[W-07 Cimetière]
  end
```

---

### 8.7 Composants partagés

| ID | Composant | Où | Tokens | Champs d'API |
| --- | --- | --- | --- | --- |
| C-01 | Barre du haut (retour AutoMirrored, titre, au plus une action) | toutes | `titleLarge`, `surface` | — |
| C-02 | Pastille de moment (`MomentChip`, existante) | M-03, M-04 | `secondaryContainer`, `labelMedium`, `small` | `steps[].moment` |
| C-03 | Carte d'étape (`StepCard`, existante ; variantes repliée, dépliée, faite) | M-03, M-04 | `surface`, `outline`, `large`, `SpaceM` | `title`, `who`, `where`, `documents`, `calls`, `cost`, `duration` |
| C-04 | Bouton d'appel (pleine largeur, ≥ 56 dp, libellé + numéro LTR ; variantes plein et contour) | M-04, M-05, M-13, M-14, M-31 | `primary`, `labelLarge`, `CallButtonMinHeight` | `phones[].number`, `label`, `hours`, `alwaysOpen` |
| C-05 | Case « Fait » (cible 48 dp, libellé TalkBack « Étape faite : … ») | M-03, M-04 | `primary`, `outline` | état local |
| C-06 | Pied de source (libellés et liens, « Vérifié le … » ; variante compacte « badge vérifié ») | M-04, M-07, M-13, M-14, W-07 | `bodySmall`, `onSurfaceVariant` | `sources[]`, `verifiedAt` |
| C-07 | Bandeau d'avertissement (variantes « plus de 6 mois » N10 et « À vérifier ») | M-03, M-04, M-07, M-13, M-14, W-07 | `warningContainer`, `warningOutline` | `stale`, `toVerify.ask` |
| C-08 | Bloc de relecture (« Relu par … » ; variante bandeau « Version en cours de relecture — vérifiez auprès de votre pompe funèbre ») | M-03, M-04, M-07 | `secondaryContainer` / `warningContainer` | `status`, `reviewers[]`, `reviewedBy[]` |
| C-09 | Bandeau de langue de repli (« Certains textes ne sont pas encore traduits : ils s'affichent en français. ») | M-03, M-04, M-13, M-14 | `infoContainer` | `fallback`, `text.lang` |
| C-10 | Bandeau hors ligne (« Hors ligne · informations du … ») | toutes les vues de données | `infoContainer` | date de synchronisation locale |
| C-11 | Valeur inconnue (« Inconnu — à vérifier auprès de … ») | M-13, M-14, M-07, W-07 | `onSurfaceVariant`, icône aide | toute valeur `UNKNOWN` ou nulle |
| C-12 | Ligne d'annuaire (nom, type, commune, distance, badges factuels, bouton d'appel facultatif) | M-05, M-11 | `bodyLarge`, `OptionMinHeight` | `name`, `type`, `commune`, `distanceM`, `onCall`, `washingRoom` |
| C-13 | Carte d'annonce (formule ou nom, date, prière, heure, mosquée ; agenda, itinéraire ; aucune métrique) | M-16, M-18, P-03, P-05 | `surface`, `titleMedium` | `gender`, `deceasedName`, `prayerDate`, `prayer`, `estimatedTime`, `mosque` |
| C-14 | Ligne du défunt (règle 4.6 ; formule selon `gender`) | M-18, W-01, P-05, P-07, A-04 | `titleLarge` | `deceasedName`, `nameVisibleUntil`, `gender` |
| C-15 | Bouton « Ajouter à mon agenda » (S-04) et lien « Itinéraire » (`geo:`) | M-16, M-18, W-01, M-13 | contour | `mosque.location`, `mosque.address`, `prayerDate`, `estimatedTime` |
| C-16 | Feuille de signalement (types-boutons qui envoient, commentaire facultatif, confirmation avec contact) | M-15, M-19, W-04, W-05 | `errorContainer` pour les résultats | `POST /reports`, `teamContact` |
| C-17 | Case de consentement (décochée, texte versionné, bouton suivant désactivé avec raison) | M-20, M-28, P-04 | `primary` | `consent_version`, `consentTextVersion` |
| C-18 | Sélecteur de commune (noms FR et NL, recherche) | M-05, M-12, M-17, M-23 | `bodyLarge` | `GET /communes` |
| C-19 | Barre d'action collante (une action principale, aide si désactivée) | M-02, M-04, P-04 | `surface`, `primary` | — |
| C-20 | États génériques (squelette, vide, erreur avec « Réessayer ») | toutes | `onSurfaceVariant` | — |
| C-21 | Dialogue de confirmation d'action définitive (contour `error`, « Annuler » en premier) | M-08, M-26, P-09, A-04, A-12 | `error` | — |
| C-22 | Bloc « lien à usage unique » (code d'invitation, lien de retrait : affiché une fois, copier, avertissement) | P-06, A-11 | `warningContainer`, chasse fixe | `withdrawalUrl`, `invitationCode` |
| C-23 | Pastille de statut d'annonce (Publiée, Retirée par …, Expirée, Détails effacés) | P-07, P-10, A-03, A-04 | `secondaryContainer` | `status`, `withdrawnBy`, `purgedAt` |
| C-24 | Texte isolé (`Bidi.ltr` pour numéros, heures, URL ; `Bidi.firstStrong` pour noms, adresses) | toutes | — | — |

## 9. Hors périmètre V1 : ne pas dessiner

- iOS (prévu en M5, fin 2027) et tablettes.
- Pré-arrangement, dossier famille partagé, espace publisher self-service avec statistiques (V2).
- Vue navigateur du partage de checklist (reportée ; le partage s'ouvre seulement dans l'app).
- Veillées, condoléances, adresse de la famille.
- Horaires de prière calculés.
- Dons, boutique, comparateur de prix, avis, classement des pompes funèbres.
- Commentaires, réactions, compteurs de vues sur les annonces.
- Flandre et Wallonie : prévues en M4 (juin à octobre 2027) ; en V1, prévoir seulement le sélecteur de région et un état « bientôt disponible » pour ces deux régions.
- Intégration des assurances et fonds funéraires (V3).
- Cimetières prévus mais pas encore ouverts.
- Connexion avec Apple (arrive avec iOS).
- Horaires de prière publiés par les mosquées sur leur fiche : hors V1 selon la spec M2-13, à confirmer (Q16).
- Rappels d'étapes et formulaire de publication dans l'app mobile : prévus par le plan mais dans aucune tâche M0 à M3 (Q14, Q22). Non dessinés.

## 10. Données d'exemple (toujours fictives)

- Défunt : « Fictif Exemple » ou la formule anonyme. Jamais un vrai nom.
- Mosquée : « Mosquée Fictif Exemple », rue de l'Exemple 1, 1000 Bruxelles.
- Pompe funèbre : « Pompes funèbres Fictif », garde 24/7.
- Cimetière : « Cimetière Fictif d'exemple », commune gestionnaire fictive.
- Consulat : « Consulat Fictif ».
- Téléphone : +32 2 000 00 00. Email : `contact@exemple.invalid`.
- Proche à qui une étape est attribuée : « Fictif Prénom ».
- Dates : décembre 2026.
- Annonce type : « Un frère de la communauté — Mosquée Fictif Exemple — jeudi 3 décembre 2026, après Dhuhr — inhumation au Cimetière Fictif d'exemple ».

## 11. Questions ouvertes qui touchent le design

Quand une question a une proposition, dessine la proposition et signale-la comme « à valider ». Quand elle n'en a pas, laisse l'écran concerné de côté ou dessine les deux variantes.

1. **Q1 — Langue au premier lancement** : A1 veut « deux questions seulement » au premier écran ; l'ADR 0008 veut une langue choisie dans l'app. Proposition : langue du téléphone si FR, NL, AR ou TR, sinon feuille M-01 ; bouton « Langue » toujours visible sur M-02. À valider.
2. **Q2 — Flandre et Wallonie au lancement** (Bruxelles seule, plan section 14) : les montrer sur M-02 avec l'état « pas encore disponible », ou les masquer jusqu'à M4 ? Et le lieu de décès `OTHER` du schéma (ni hôpital, ni domicile) : faut-il une troisième option sur M-02 ?
3. **Q3 — Premier lancement hors réseau** : N4 couvre « après la première ouverture ». Embarquer un instantané du contenu dans l'APK ? Et un bouton « 112 » statique est-il admis sans source ni date (N10) ?
4. **Q4 — « Commune du décès » et « mosquée choisie »** : le schéma des appels (`call_target` sans clé) suppose que l'app les connaît, mais M-02 ne les demande pas. Proposition : les demander au moment de l'appel (M-05) et les retenir sur le téléphone.
5. **Q5 — Annonces reçues par un abonné** : le flux public n'a ni nom ni identifiant ; le nom n'arrive que par l'accusé de réception (M2-32). Faut-il une route `/me/…` qui liste les annonces reçues (segment « Annonces reçues » de M-16) ? Contrat à écrire.
6. **Q6 — Signaler et partager depuis l'app** : M-19 et le bouton « Partager » de M-18 exigent l'identifiant court dans la réponse d'abonné ; aucune tâche du calendrier ne les prévoit (M3-08 ne couvre que les fiches). V1 ou renvoi vers la page web ?
7. **Q7 — Taille du texte dans l'app** : réglage propre (par exemple 100 / 130 / 160 %) ou seulement le réglage d'Android ?
8. **Q8 — Thème manuel** : ajouter « Clair / Sombre / Comme le téléphone » (utile la nuit sur le téléphone d'un proche) ?
9. **Q9 — Moment de la demande des compteurs d'usage** (F4) : « hors du premier écran » ; proposition : seulement dans M-27 plus une carte discrète unique en bas de M-03. À valider avec le privacy-officer.
10. **Q10 — Langue des notifications** : suit-elle la langue de l'app par défaut (D1 la cite à part) ?
11. **Q11 — Partage de checklist** : règle de fusion quand deux proches cochent en même temps ; un appareil peut-il suivre plusieurs partages ; que faire des étapes locales à l'ouverture d'un partage ; qui peut arrêter le partage (toute personne qui a la clé d'écriture) ?
12. **Q12 — `REPATRIATION_OTHER` sans fiche consulat**, et pas de bouton d'appel pour un fonds funéraire ou un assureur (`call_target`) : comportement de l'app à définir (point de revue M1-02, à trancher avec l'architecte avant janvier).
13. **Q13 — Suppression « en un tap »** (N9) : une confirmation est-elle admise ?
14. **Q14 — Rappels d'étapes** : N1 autorise « les rappels d'étapes qu'il a lui-même cochées », mais aucune tâche M0-M3 ne les prévoit. V1 ou post-V1 ? Non dessinés ici.
15. **Q15 — Fournisseur de tuiles de carte** (à décider avant M3-07, revue privacy) : carte hors ligne ? style sombre ? Le fournisseur voit l'IP et la zone consultée.
16. **Q16 — Horaires de prière des mosquées** (B2) : hors V1 selon M2-13 et la section 14 ; à confirmer qu'aucun bloc vide n'est attendu sur M-14.
17. **Q17 — Libellés des prières** (Fajr, Dhuhr, Jumu'a…) dans les quatre langues : translittération neutre à valider par les mosquées partenaires et les traducteurs. Et l'écart « Prière de janaza » (ADR 0004, notification) / « Prière funéraire » (ADR 0005, aperçu) : un seul terme ?
18. **Q18 — « Republier avec une autre date »** (M2-25) et remise du lien de retrait : le portail doit-il proposer « Envoyer par WhatsApp » pour le lien de retrait (risque qu'il soit transféré dans un groupe), ou seulement « Copier » ?
19. **Q19 — Signalement depuis une page cimetière** (W-07) : aucune route prévue côté Astro.
20. **Q20 — Racine du domaine public, page de liste des cimetières et URL publique de la politique de confidentialité** (exigée par Google Play) : non décrites.
21. **Q21 — Texte de la notification silencieuse** d'une annonce reçue après le jour de la prière (ADR 0004, point 5).
22. **Q22 — Formulaire de publication dans l'app mobile** : la section 8 du plan dit « l'app mobile offre le même formulaire », mais aucune tâche M3 ne le prévoit. Le portail responsive (P-04) couvre le critère « depuis son téléphone ». Post-V1 ?
23. **Q23 — Organisation qui publie sur la page publique** : la vue de page ne porte que la mosquée. Afficher « Publiée par <pompe funèbre> » renforcerait la confiance ; non prévu.
24. **Q24 — Boutons de la page publique** : l'API accepte aussi `FALSE_ANNOUNCEMENT` et `WRONG_INFO`, mais l'ADR 0005 ne prévoit que deux boutons. Garder deux ?
25. **Q25 — Police arabe** (ADR 0008) : non choisie ; la passe manuelle de mars validera interlignes et longueurs réelles.
26. **Questions du plan, section 14, qui touchent l'UI** : qui traite les retraits la nuit et le week-end (le texte « en moins d'une heure en journée » en dépend) ; case de consentement de l'article 9 dans le portail en attente de l'avocat ; nom définitif de l'app (« Janaza BE », compréhension « cenaze » en turc) ; texte final de la case de consentement au nom (L-01).

## Annexe A — Le plan en bref

### Vision

- **V1** (Android, 2026-11 → 2027-06) : le guide des 72 heures, la carte et l'annuaire vérifiés, les annonces de janaza. Bruxelles d'abord, puis Anvers, Gand, Liège, Charleroi.
- **V2** (Android + iOS, 2027-09 → 2028-05) : pré-arrangement, dossier famille partagé, espace publisher self-service.
- **V3** (2028+) : flux de données des communes, intégration des assurances rapatriement et fonds funéraires.

### Roadmap

| Jalon | Dates | Contenu |
|---|---|---|
| M0 Terrain | 2 nov → 18 déc 2026 | Entretiens (intercommunale, EMB, pompes funèbres, familles), inventaire des cimetières, structure juridique |
| M1 Contenu et carte BXL | 7 déc 2026 → 26 févr 2027 | Checklists Bruxelles, relecture, traductions, fiches des 19 communes, **maquettes des 5 écrans clés** |
| Ramadan 2027 | ≈ 8 févr → 9 mars 2027 | Mosquées partenaires signées avant |
| M2 Backend et portail | 11 janv → 19 mars 2027 | API, portail publisher, admin, pages publiques, expiration |
| M3 Android bêta fermée | 22 mars → 14 mai 2027 | 3 mosquées, 2 pompes funèbres, 30 familles volontaires |
| **Lancement public Bruxelles** | **31 mai 2027** | Play Store, communication par les mosquées, flyers dans les salles de lavage |
| M4 Flandre et Wallonie | juin → oct 2027 | Anvers, Gand, Liège, Charleroi |
| M5 iOS | sept → déc 2027 | Compose Multiplatform |
| M6 Pré-arrangement | janv → mai 2028 | V2 |

### Décisions du fondateur qui touchent les écrans

- Nom du défunt **anonyme par défaut** ; nom seulement avec la case de consentement (2026-10-28).
- Lancement à **Bruxelles seule**, UI en FR, NL, AR et TR dès le premier jour.
- Notifications **toujours sans nom** ; nom affiché jusqu'au lendemain de la prière ; masquage immédiat sur signalement d'un proche.
- Première annonce d'un publisher : annonce test pendant l'appel de vérification, puis diffusion immédiate avec relecture a posteriori.
- Report de la prière possible vers plus tard, dans les 10 jours ; un seul push « mise à jour ».
- Partage de checklist chiffré, ouvert dans l'app seulement, 30 jours.
- Compteurs d'usage seulement avec accord explicite, demandé hors du premier écran.
- Destinations V1 : inhumation en Belgique, rapatriement Maroc, Turquie, « autre pays » générique.
- Pas d'horaires de prière calculés ; pas de veillées ni de condoléances.
- Bêta : bandeau « Version en cours de relecture » sur une checklist pas encore relue ; le lancement public exige des checklists relues.
- Cimetières prévus mais pas encore ouverts : non affichés.
- Pompes funèbres : zones décrites au niveau de la région.
- Relecteurs des checklists nommés seulement avec leur accord écrit.
- Signalement « nom publié sans accord » : sans commentaire libre, masquage immédiat, puis contact de l'équipe affiché ; aucune coordonnée de la famille stockée.
- Page publique : « Informations mises à jour » sans l'heure de la correction.
