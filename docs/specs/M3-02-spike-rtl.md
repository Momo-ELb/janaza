# M3-02 — Spike RTL : Compose Multiplatform, pseudo-locale `ar-XB` et captures d'écran

- **Statut** : terminé
- **Date** : 2026-10-29
- **Rédigé par** : rôle `mobile-dev`
- **Tâches** : M3-02, sur le socle de M3-01 (`/mobile`)
- **Exigences** : N2, N3, A1, A2, A5 ; ADR 0008 (points 3, 6 et 7) ; risque « Compose Multiplatform iOS et RTL » de la section 12 du plan

## 1. Question

La section 12 du plan classe le RTL sous Compose Multiplatform (CMP) comme un risque moyen, avec un repli Flutter pour les écrans concernés. L'ADR 0008 (point 7) suppose en plus que la pseudo-localisation d'Android n'atteint pas les ressources de CMP, et prévoit un repli dans ce cas.

Le spike devait établir, sans texte arabe et sans émulateur :
1. si la mise en page s'inverse en `ar-XB` ;
2. si les textes s'affichent de droite à gauche, ou sinon si le repli de l'ADR 0008 fonctionne ;
3. si les écrans restent lisibles avec une police à 200 % ;
4. si tout cela se vérifie sur la JVM, avec des captures de référence qui font échouer le build.

## 2. Ce qui a été construit

- **Deux écrans**, dans `mobile/shared` (code commun), avec un contenu FR fictif lu dans `composeResources` :
  - l'écran d'entrée A1 (`EntryScreen`, état et intentions dans `EntryViewModel`) : région, lieu (hôpital ou domicile), destination ;
  - une carte d'étape (`StepCard`, dans `StepScreen`) : moment, titre, qui appeler et bouton « Appeler maintenant » de 56 dp au moins, puis qui, où et quels documents.
- **Un point de passage unique pour les textes d'UI** : `uiText(Res.string.…)` lit la ressource puis applique `LocalTextTransform`, l'identité dans l'app. Les données (numéro de téléphone, plus tard le contenu des checklists) n'y passent pas.
- **Des tests sur la JVM** dans `mobile/androidApp/src/test/`, sous Robolectric 4.17 avec Roborazzi 1.76.0 :
  - `PseudoLocaleSpikeTest` : ce que les pseudo-locales atteignent ;
  - `EntryScreenScreenshotTest` et `StepScreenScreenshotTest` : les captures de référence ;
  - `EntryScreenTest` et `StepCardTest` : sémantique TalkBack, tailles de cible, inversion des positions ;
  - `RtlDirectionGuardTest` : le code d'UI n'utilise que start et end.

## 3. Ce qui marche

| # | Constat | Preuve |
| --- | --- | --- |
| 1 | Le qualificatif `ar-rXB` met Compose en `LayoutDirection.Rtl`, sans code de notre part. | `PseudoLocaleSpikeTest` (« ar-XB lays Compose out right to left »). |
| 2 | AAPT2 pseudo-localise bien les ressources Android (`res/values`) du build de debug : `app_name` devient `‏‮Janaza‬‏ ‏‮BE‬‏` en `ar-XB` et `[Ĵåñåžå βÉ one two]` en `en-XA`. | `aapt2 dump resources` sur l'APK de debug ; `PseudoLocaleSpikeTest`. |
| 3 | Le repli de l'ADR 0008 fonctionne. `PseudoLocales` (code de test) reproduit exactement les deux algorithmes d'AAPT2 : chaque mot entouré de RLM RLO … PDF RLM (`ar-XB`), et les mots de remplissage de `en-XA` (environ +50 %). Les tests comparent leur sortie à celle d'AAPT2 sur `app_name`. | `PseudoLocaleSpikeTest` ; captures `*_ar-XB_rtl_*`. |
| 4 | La mise en page s'inverse entièrement : titres et textes alignés à droite, boutons radio et icônes du côté du début, flèche « Voir les étapes », flèche de retour et icône de liste inversées (`Icons.AutoMirrored`). Le titre de l'écran d'entrée commence à 16 dp du bord droit en RTL, et du bord gauche en LTR. | Captures ; `EntryScreenTest` (« in RTL the title starts on the right »). |
| 5 | Un numéro de téléphone reste lisible de gauche à droite dans une mise en page RTL, grâce à `TextDirection.Ltr`. Un numéro « nu » prend la direction RTL du paragraphe : `+32 2 000 00 00` se lirait `00 00 000 2 +32`. Le libellé TalkBack isole le numéro entre LRI et PDI. | `PseudoLocaleSpikeTest` (direction de paragraphe résolue) ; `StepCardTest` ; capture `A2-step_ar-XB_rtl_light.png`. |
| 6 | À 200 %, les écrans restent lisibles : les textes passent à la ligne, rien n'est tronqué, et le bouton d'appel garde 56 dp au moins. `@Config(fontScale = 2f)` de Robolectric applique l'échelle non linéaire d'Android 14 et plus, comme un vrai téléphone. | Captures `*_font200_*` ; `StepCardTest` (« at 200 percent the call button keeps 56 dp »). |
| 7 | Les captures échouent sur une différence. `roborazzi.test.verify=true` compare chaque capture à son image de référence pendant `./gradlew build`, sans émulateur. | `mobile/gradle.properties` ; 16 images de référence. |
| 8 | Toutes les paires texte/fond des deux écrans atteignent le contraste AAA (7:1), en clair comme en sombre. Les bordures et contrôles atteignent 3:1. | `JanazaColorsContrastTest` (module `shared`). |

**Défaut trouvé par le spike, corrigé.** À 200 % en RTL, le libellé allongé de « Voir les étapes » poussait la flèche hors du bouton. Le libellé prend maintenant `weight(1f, fill = false)` : il passe à la ligne, la flèche reste. Même correction pour le bouton d'appel. La capture `A1-entry_ar-XB_rtl_font200_*.png` le montre.

## 4. Ce qui ne marche pas, ou pas encore

- **La pseudo-localisation n'atteint pas les ressources de CMP** : la limite que l'ADR 0008 supposait est confirmée. CMP empaquette ses chaînes comme des assets (`assets/composeResources/be.mazipro.janaza.shared.resources/values*/strings.commonMain.cvr`). AAPT2 ne les touche pas, et aucune variante `values-ar-rXB` n'est générée. En `ar-XB` comme en `en-XA`, `stringResource(Res.string.entry_title)` renvoie « Les premières 72 heures ». Le test « does not reach Compose Multiplatform resources » le vérifie : s'il échoue un jour, CMP aura comblé ce manque et le repli pourra disparaître.
- **Conséquence pour l'essai manuel** (ADR 0008, point 7) : sur un téléphone réglé en `ar-XB`, la mise en page s'inverse, mais les textes restent en français, dans le bon sens. Cet essai ne vérifie donc que la mise en page.
- **Robolectric tourne en API 36, et non en API 37 (`targetSdk`)**. Espresso, utilisé par les tests Compose pour la synchronisation, appelle `InputManager.getInstance()` par réflexion. Android 17 a supprimé cette méthode. Le problème touche Espresso 3.5.1, tiré par `ui-test-junit4` 1.12.1, mais aussi la dernière stable 3.7.0. Les tests utilisent donc Android 16 (`androidApp/src/test/resources/robolectric.properties`). Il faudra repasser en API 37 quand androidx.test le permettra.
- **JDK 25** : Robolectric 4.17 a besoin de `--add-exports=java.base/jdk.internal.access=ALL-UNNAMED` sur la JVM des tests (`androidApp/build.gradle.kts`).
- **`ar-XB` inverse aussi les chiffres** : « 1000 Bruxelles » s'affiche « sellexurB 0001 ». C'est un effet de la pseudo-locale (le caractère RLO force tout le mot), pas un défaut de l'app : en arabe, les chiffres latins restent dans l'ordre (ADR 0008, point 6).
- **Non vérifié par ce spike** :
  - les vrais textes arabes (longueur réelle, ligatures, hauteur de ligne) et la police arabe embarquée, qui n'est pas encore choisie. La passe manuelle de mars prévue par l'ADR 0008 reste nécessaire ;
  - TalkBack sur un vrai téléphone, et l'essai manuel en `ar-XB` : aucun appareil ni émulateur n'était disponible ;
  - iOS, qui ne compile pas sans Mac (M5, ADR 0002).
- **Stabilité des images** : les captures dépendent du rendu de Robolectric (Skia natif, polices d'android-all). À versions égales, le rendu est le même sous Linux, en local comme en CI. Une montée de version de Robolectric, de Compose ou de Roborazzi demandera de réenregistrer les images et de les revoir.
- **CI** : `.github/workflows/mobile.yml` construit `mobile/` (ajouté le 2026-10-29). Les 16 captures sont identiques au pixel dans un conteneur Ubuntu 24.04 ; le seul écart possible restant est le jeu d'instructions du processeur du runner (AVX-512 ou AVX2), que le premier passage réel tranchera.

## 5. Repli utilisé

C'est le repli prévu par l'ADR 0008, point 7 : un fournisseur de textes réservé aux tests, avec la direction RTL donnée par le qualificatif `ar-rXB`.

- **Dans l'app** (`shared`) : `uiText()` lit la ressource CMP puis applique `LocalTextTransform`, une `CompositionLocal` qui vaut l'identité. Les ressources restent dans `composeResources`, partagées avec iOS en M5.
- **Dans les tests** (`androidApp/src/test/.../testing/PseudoLocales.kt`), `ArXbFallback` allonge le texte comme `en-XA`, puis l'inverse mot par mot comme `ar-XB`. Le test pose le qualificatif `ar-rXB`, ce qui donne la mise en page RTL d'Android : la direction n'est pas forcée par du code de test.
- **Règle qui en découle** : tout texte d'UI passe par `uiText()`, jamais par `stringResource()` directement. Un texte qui contourne `uiText()` resterait en français, dans le sens normal, dans les captures RTL, et le défaut passerait inaperçu.

## 6. Captures de référence

Dossier : **`mobile/androidApp/screenshots/`**, 16 images PNG (environ 95 Ko chacune, 1,5 Mo en tout), sur un téléphone de 360 × 800 dp en xhdpi (720 × 1600 px) :

| Écran | FR, LTR | `ar-XB`, RTL | FR, 200 % | `ar-XB`, RTL, 200 % |
| --- | --- | --- | --- | --- |
| A1, entrée | `A1-entry_fr_{light,dark}.png` | `A1-entry_ar-XB_rtl_{light,dark}.png` | `A1-entry_fr_font200_{light,dark}.png` | `A1-entry_ar-XB_rtl_font200_{light,dark}.png` |
| A2, étape | `A2-step_fr_{light,dark}.png` | `A2-step_ar-XB_rtl_{light,dark}.png` | `A2-step_fr_font200_{light,dark}.png` | `A2-step_ar-XB_rtl_font200_{light,dark}.png` |

- **Enregistrer** de nouvelles références : `cd mobile && ./gradlew recordRoborazziDebug`, puis relire les images avant de les committer.
- **Vérifier** : `./gradlew build` compare, et échoue sur une différence. Les images de comparaison vont dans `androidApp/build/outputs/roborazzi/`.
- **Garde « noms fictifs »** (`infra/ci/check-fictitious-names.sh`) : le dossier est hors de son périmètre (tests, e2e, seeds, fixtures, staging), donc aucune exclusion n'est nécessaire. Le garde et son `--self-test` passent. Une image ne peut afficher que ce que le code de test lui donne, et ce code (`androidApp/src/test/`) reste dans le périmètre et passe le garde. Contrôle effectué : la même image copiée sous `src/test/` est bien refusée, comme fichier binaire. Les captures doivent donc rester hors des chemins de test.

## 7. Conclusion

**Sur Android, le RTL fonctionne avec Compose Multiplatform.** La mise en page s'inverse d'elle-même avec la locale, les icônes directionnelles s'inversent, les numéros restent de gauche à droite, et tout se vérifie sur la JVM par des captures qui bloquent le build. Le seul manque, l'absence de pseudo-localisation des ressources de CMP, est couvert par le repli prévu, en peu de code.

Le risque de la section 12 est levé pour Android : le repli Flutter n'est pas nécessaire. Il reste ouvert pour iOS jusqu'en M5, et pour les vrais textes arabes jusqu'à la passe de mars.

## 8. Faut-il amender l'ADR 0008 ?

Oui, par une section datée, sans réécrire la décision. Propositions, à rédiger par le rôle `architect` :

1. **Point 7** : la « limite connue » est confirmée (section 4). Le repli devient la règle, décrit à la section 5 : `uiText()` et `LocalTextTransform` dans `shared`, `PseudoLocales` (copie des algorithmes d'AAPT2) dans les tests, direction donnée par le qualificatif `ar-rXB`. Tout texte d'UI passe par `uiText()`.
2. **Point 7, essai manuel** : en `ar-XB` sur un téléphone, seule la mise en page est vérifiée. Pour voir aussi les textes inversés à la main, il faudrait un réglage réservé au build de debug qui applique le repli dans l'app. Ce réglage n'est pas fait ; à décider.
3. **Point 7** : les tests Robolectric tournent en API 36 tant qu'androidx.test n'accepte pas l'API 37 (section 4).
4. **Point 6, isolation** : un numéro de téléphone, une heure ou une URL seuls utilisent `TextDirection.Ltr`. Insérés dans une phrase, ils sont isolés par **LRI**…PDI (U+2066), et non par FSI : FSI prend la direction du premier caractère fort, et un numéro n'en a pas. FSI…PDI reste le bon choix pour un nom ou un lieu en alphabet latin (`Bidi.ltr` et `Bidi.firstStrong` dans `shared`).
5. **Point 6, contrôle** : la « règle detekt ou contrôle de CI » est un test JVM, `RtlDirectionGuardTest`. Il refuse dans le code d'UI : `Left`, `Right` et `Absolute`, les arguments `left =` et `right =`, un `LocalLayoutDirection` imposé, et les icônes directionnelles hors `AutoMirrored`. Il se teste lui-même sur des exemples.
6. **Point 3** : le mobile a deux fichiers de statut, et non un seul :
   - `mobile/shared/translations.yaml` pour `composeResources` ;
   - `mobile/androidApp/translations.yaml` pour les ressources Android. Le libellé du lanceur `app_name` doit y rester, car le système le lit avant Compose.

   Le contrôle CI du point 4 existe pour le mobile : `TranslationStatusTest` vérifie les clés, la cohérence des statuts, et que `values-nl`, `values-ar` et `values-tr` ne contiennent que des textes `relu`. Ces trois fichiers existent mais restent vides : une chaîne vide y remplacerait le repli FR par un texte vide.

**Hors ADR, à confirmer par le rôle `ux-designer`** : la carte d'étape place « qui appeler » et le bouton « Appeler maintenant » juste sous le titre, avant qui, où et quels documents. C'est le premier besoin de la persona Samira (« qui appeler maintenant »). Cet ordre permet aussi de voir le bouton sans faire défiler l'écran, même à 200 %.
