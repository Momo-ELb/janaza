# Milestones

Chaque milestone commence par des maquettes dans Claude Design et se termine avec une CI verte.

## 1. Savoir quoi faire, sans réseau — terminé (0.1.0)

Maquettes : [Janaza BE — Milestone 1 (nouvelle version)](https://claude.ai/artifact/3iGy3NXrbbdF1Zfz7CN8dC)

- Trois questions : lieu du décès, région, pays de l'enterrement.
- Guide en quatre moments, de l'appel au médecin à la succession.
- Documents à rassembler et documents que l'on reçoit.
- Contacts : urgences, consulats du Maroc et de Turquie, cimetières avec une parcelle musulmane, lignes d'écoute.
- Recherche d'une mosquée, d'une pompe funèbre ou d'une maison communale sur la carte du téléphone.
- Français, néerlandais, anglais. Thème clair et sombre.

Règles vérifiées par `FirstMilestoneSpec` :

| Règle | Promesse |
| --- | --- |
| S1 | Après trois réponses, un geste prépare l'appel au médecin de garde |
| S2 | Un numéro de téléphone est accessible avant toute réponse |
| S3 | Une étape faite laisse la place à la suivante, même après fermeture de l'écran |
| S4 | Un document coché dans une étape l'est aussi dans la liste des documents |
| S5 | Une étape confiée à un proche montre son prénom dans le guide et dans la liste envoyée |
| S6 | Une famille qui hésite peut choisir plus tard, et le guide suit |
| S7 | Un enterrement en Turquie n'ouvre que les consulats de Turquie |
| S8 | Les règles affichées sont celles de la région |
| S9 | Un contact se trouve sans accents, et des coordonnées non confirmées le disent |
| S10 | Tout effacer ramène à la première question |
| S11 | Chaque étape dit d'où vient son information |

## 2. Contenu relu et bêta fermée

- Relecture par une pompe funèbre et une mosquée, corrections, date de vérification à jour.
- Numéros du consulat du Maroc et coordonnées des cimetières confirmés par téléphone.
- Turc et arabe, traduits par des personnes et pas par l'app.
- Projet Firebase pour Crashlytics, clé de signature, fiche Google Play, puis test fermé avec quelques proches.

## 3. Lieux près de soi

- Carte dans l'app, distance, accès des cimetières.
- Mosquées avec une salle de toilette mortuaire, une fois vérifiées une par une.
- À décider : la permission de localisation, et le fournisseur de carte.

## 4. Annonces de prière funéraire

Les mosquées et pompes funèbres vérifiées publient l'heure et le lieu de la prière ; les personnes abonnées reçoivent une notification.

C'est le premier milestone qui demande un serveur. À décider avant de commencer :

- où héberger les données, en Europe ;
- qui vérifie une mosquée ou une pompe funèbre, et comment ;
- ce qu'une annonce peut contenir, avec l'accord de la famille, et quand elle s'efface.

## 5. Autres langues et iPhone

- Russe, espagnol, italien.
- Version iPhone : une app séparée, puisque celle-ci est en Android natif.
