---
name: ESAM Sauvegarde
description: La charte ESAM au service d'une question, la carte peut-elle être formatée ?
colors:
  black: "#111111"
  white: "#FFFFFF"
  glacier: "#AFC8E8"
  yellow: "#FFD400"
  red: "#E6332A"
  night-background: "#111111"
  night-surface: "#1B1E23"
  night-surface-high: "#222831"
  night-selected: "#24384F"
  night-text: "#F2F4F7"
  night-text-secondary: "#B4BDCA"
  night-outline: "#8792A1"
  night-grid: "#3A414B"
  night-band: "#24384F"
  night-on-band: "#F2F4F7"
  night-accent: "#AFC8E8"
  night-success: "#6FD08C"
  night-success-container: "#12301D"
  night-warning: "#FFB35C"
  night-warning-container: "#3A2A10"
  night-failure: "#FF8A80"
  night-failure-container: "#401B1B"
  day-background: "#F5F7FA"
  day-surface: "#FFFFFF"
  day-surface-high: "#EEF3FA"
  day-selected: "#DCE8F7"
  day-text: "#111111"
  day-text-secondary: "#444C58"
  day-outline: "#59636F"
  day-grid: "#C9D1DC"
  day-accent: "#1D4F86"
  day-success: "#1F7A3D"
  day-success-container: "#E2F3E7"
  day-warning: "#8A4B00"
  day-warning-container: "#FFEFD9"
  day-failure: "#B3261E"
  day-failure-container: "#FDE9E7"
typography:
  display:
    fontFamily: "Anton"
    fontSize: "84sp"
    lineHeight: "84sp"
  headline-large:
    fontFamily: "Anton"
    fontSize: "30sp"
  headline-medium:
    fontFamily: "Anton"
    fontSize: "26sp"
  headline-small:
    fontFamily: "Anton"
    fontSize: "21sp"
  title-large:
    fontFamily: "Montserrat"
    fontSize: "20sp"
    fontWeight: 700
  title-medium:
    fontFamily: "Montserrat"
    fontSize: "17sp"
    fontWeight: 700
  body-large:
    fontFamily: "Montserrat"
    fontSize: "17sp"
    fontWeight: 500
    lineHeight: "24sp"
  body-medium:
    fontFamily: "Montserrat"
    fontSize: "16sp"
    fontWeight: 500
    lineHeight: "24sp"
  label-medium:
    fontFamily: "Montserrat"
    fontSize: "14sp"
    fontWeight: 600
rounded:
  button: "10dp"
  panel: "12dp"
spacing:
  tight: "8dp"
  normal: "12dp"
  edge: "16dp"
components:
  main-action:
    backgroundColor: "{colors.glacier}"
    textColor: "{colors.black}"
    typography: "{typography.title-medium}"
    rounded: "{rounded.button}"
    height: "60dp"
  secondary-action:
    textColor: "{colors.night-text}"
    typography: "{typography.title-medium}"
    rounded: "{rounded.button}"
    height: "60dp"
  panel:
    backgroundColor: "{colors.night-surface}"
    rounded: "{rounded.panel}"
    padding: "16dp"
---

# Design System: ESAM Sauvegarde

> Règles d'interface de Julok, à appliquer avec cette charte : `REGLES-INTERFACE.md`. En cas de conflit,
> le cahier des charges passe d'abord, puis cette charte, puis le skill impeccable, puis ces règles.

Tiré du code Android (`android/app/src/main/kotlin/fr/julok/esamsauvegarde/ui`, surtout `Theme.kt`, `Components.kt` et `ScreenFrame.kt`). Le code fait foi : changer une valeur là-bas, puis ici.

## Overview

**Le bilan de la cordée.** L'appli se lit comme un point de fin d'intervention : une réponse courte, en gros, puis le détail pour qui le veut. Elle appartient à la famille ESAM (bandeau glacier, logo rond, Anton en capitales), mais la marque se tient en haut de l'écran : tout ce qui porte une couleur en dessous veut dire quelque chose.

- Une question par écran, une action principale, toujours en bas.
- Fonds unis, traits nets. Ni dégradé, ni ombre, ni image décorative.
- Le thème suit le téléphone : sombre la nuit et en voiture, clair en plein soleil.

## Colors

Les couleurs ont un rôle, pas une place. `EsamColors` donne la bonne valeur selon le thème ; aucune couleur en dur dans un écran.

| Rôle | Quand | Jamais |
|---|---|---|
| Glacier `#AFC8E8` | bandeau du thème clair, bouton principal, onglet choisi, avancement (thème sombre) | pour dire « réussi » |
| Accent clair `#1D4F86` | même rôle sur fond blanc, où le glacier ne se lit pas | dans le bandeau, glacier ou bleu nuit |
| Bleu nuit `#24384F` | bandeau du thème sombre, souligné d'un trait glacier ; ligne choisie | en thème clair |
| Vert | réussite **prouvée et complète** : deux copies vérifiées, ou ce qu'un contrôle vient de confirmer | pour « copié », « envoyé » ou « branché » sans vérification, ni pour une sauvegarde sur le SSD seul, un réglage ou une connexion |
| Orange | quelque chose à faire ou à ne pas faire : rebrancher, « Ne pas formater » | pour décorer ou mettre en valeur |
| Rouge | échec, ou fichier absent d'un support où il devrait être | pour un simple avertissement |
| Jaune `#FFD400` | logo, repère du clavier | pour un état : trop proche de l'orange |
| Gris | précision, support non lu, travail en attente | pour un texte qu'il faut lire |

**Règle de l'icône et du mot.** Une couleur n'est jamais seule : une icône et un mot l'accompagnent toujours.

**Le thème clair est gardé** : il tient les contrastes. Valeurs calculées, texte sur tous les fonds du thème :

| | Sombre | Clair | Minimum visé |
|---|---|---|---|
| Texte | 10,9 à 17,1 | 15,2 à 18,9 | 4,5 |
| Texte secondaire | 6,3 à 10 | 7 à 8,7 | 4,5 |
| Vert | 6,3 à 10 | 4,3 à 5,4 | 4,5 en texte, 3 en icône |
| Orange | 6,8 à 10,7 | 5,5 à 6,8 | 4,5 |
| Rouge | 5,2 à 8,3 | 5,3 à 6,5 | 4,5 |
| Contour des boutons | 3,8 à 6 | 4,9 à 6,1 | 3 |
| Noir sur glacier | 11 | 11 | 4,5 |
| Texte du bandeau | 10,9 | 11 | 4,5 |

Le 4,3 du vert ne concerne que le fond « sélectionné » du thème clair, où aucun texte vert n'est écrit.

**Le bandeau ne doit pas éblouir.** La nuit, un aplat glacier était la surface la plus claire de l'écran. Il passe au bleu nuit, environ quinze fois moins lumineux ; le glacier reste sur le trait, le bouton principal et l'onglet choisi. Les icônes de la barre d'état d'Android suivent : blanches la nuit, noires le jour.

Les couleurs du fond d'écran d'Android (Dynamic Color) sont écartées : l'orange et le vert doivent garder leur sens chez tout le monde.

## Typography

Deux polices embarquées, sous licence OFL (`assets/licences`).

- **Anton**, pour les titres et les grands chiffres seulement. En capitales à l'écran ; TalkBack reçoit le texte d'origine (`Title`).
- **Montserrat**, pour tout le reste, à partir de la graisse 500 : les graisses fines disparaissent au soleil.

Un titre se coupe en lignes équilibrées (`LineBreak.Heading`), un texte sans mot isolé en bas (`LineBreak.Paragraph`). Un nom de fichier DJI se coupe après un tiret bas, jamais au milieu de l'heure (`LongNames`).

Le pourcentage fait 84 sp : il se lit à bout de bras. Les textes courants font 16 ou 17 sp. Seuls le nom des onglets, la version et la légende des courbes descendent à 13 ou 14 sp.

**Un nom ne se met jamais en capitales** : intervention, fichier, dossier et appareil s'affichent en Montserrat, tels qu'écrits sur le SSD.

Les grands nombres prennent une espace (« 10 000 fichiers »), et un nombre ne se sépare pas de son unité en fin de ligne (`readable`). Police du système agrandie : tout suit jusqu'à 2 fois, sauf le bandeau, le pourcentage et les onglets, qui s'arrêtent avant de se couper. Les icônes suivent la police jusqu'à 1,6 fois, et se centrent sur la première ligne du texte (`LeadIcon`).

## Layout

- `ScreenFrame` : bandeau, contenu qui défile, action fixe en bas. Téléphone couché, l'action passe à droite pour laisser la hauteur au contenu, et le titre de l'écran remplace le nom de l'appli dans le bandeau.
- **Séparer par l'espace.** Dans l'ordre : espace, titre de rubrique, filet, fond teinté, trait ; on s'arrête au premier qui suffit. Une rubrique de page n'a jamais de cadre (`Group`), une liste a des filets (`Rule`).
- **Une seule verticale.** Titres, icônes et textes partent du bord gauche. Une ligne choisie ou touchée déborde de 12 dp dans la marge (`Modifier.line`) : son texte, lui, ne bouge pas. Les actions de fin de ligne et les tailles de fichier finissent au bord droit.
- Bords de 16 dp, 8 dp à l'intérieur d'un groupe (pourcentage, barre, compte), 12 dp entre deux éléments, 20 à 24 dp avant un nouveau groupe, 8 dp entre deux boutons. Largeur du contenu limitée sur grand écran.
- L'ordre d'un écran : la réponse, en Anton, puis ce qui l'explique, puis l'état des supports, puis le détail replié. S'il y a un bilan à lire, les supports se résument en une ligne (`Supports`), avant lui.
- Le geste annoncé par le texte est le bouton fixe en bas, jamais un bouton que la police agrandie pousse hors de l'écran.
- Une longue liste passe par `ListBody`, qui ne construit que ce qui se voit.

## Elevation & Depth

Aucune ombre, et presque aucune boîte. Restent encadrés : ce qui engage les données (`Answer`, `Notice` en orange, rouge ou vert), car en plein soleil un fond teinté seul s'efface ; les champs, les puces et les boutons secondaires. Une information neutre n'a que son fond.

## Motion

Le mouvement montre ce qui change, il ne décore pas.

- Changement d'onglet : le contenu apparaît en 200 ms, le bandeau et les onglets ne bougent pas. Aller plus loin ou revenir : il glisse en plus de 48 dp, du côté où il se trouve (`Trail`). L'ancien part d'un coup : jamais deux verdicts superposés.
- Détail replié (`Folded`) : 200 ms, la flèche suit.
- Lecture en cours : un petit cercle, toujours à côté d'une phrase.
- Aucune animation à la réussite, aucun rebond. Tout s'arrête si les animations sont coupées dans Android.

## Shapes

- Boutons, puces et flèches de date : coins de 10 dp, contour de 2 dp.
- Messages : coins de 12 dp, trait de 2 dp s'ils portent un état. Lignes choisies : coins de 12 dp, fond seul.
- Rond : seulement le logo, les voyants et l'icône de lancement.

## Components

- **Bandeau** : logo, ESAM SAUVEGARDE, version, roue dentée. Écran suivant : retour et titre. Glacier et trait noir le jour, bleu nuit et trait glacier la nuit.
- **Bouton principal** (`MainAction`) : 60 dp, glacier, texte et contour noirs. Un seul par écran. Bloqué, il dit ce qui manque (« Branchez la carte ») ; occupé, il dit ce qu'il fait.
- **Bouton secondaire** (`SecondaryAction`) : 60 dp, contour seul. **Action discrète** (`QuietAction`) : 60 dp, texte seul, pour le rare. Même hauteur et même largeur dans un groupe : le fond et le contour disent lequel compte le plus.
- **Réponse** (`Answer`) : la réponse en Anton, la raison dessous, une précision au besoin. Pour le bilan d'une carte, le départ, un support débranché, une carte vide. Lue par TalkBack dès qu'elle change.
- **Bilan d'une carte** (`CardVerdict`) : les mots du moteur. Orange tant qu'il n'y a pas deux copies vérifiées. En vert seulement, l'ordre s'inverse : « La carte peut être formatée dans l'appareil », puis « Deux copies vérifiées, SSD et Drive. »
- **De quelle carte parle-t-on** : la réponse nomme la carte branchée (l'appareil, sinon le nom du support). Si la dernière sauvegarde concerne une autre carte, son titre le dit et ses coches perdent le vert.
- **Question sur le SSD** (`SupportQuestion`, `SsdAnswers`) : la question en haut, les deux réponses fixes en bas. Tant qu'elle est posée, la consigne « Ne pas formater » reste, mais sur une ligne : une seule alerte encadrée.
- **Supports** (`Supports`) : trois lignes, ou une seule qui s'ouvre à côté d'un bilan. Jamais repliée s'il reste un choix à faire.
- **Saisie de l'intervention** : date, animal et lieu se voient ensemble sans défiler, en taille normale. Un texte ajouté au-dessus se paie ailleurs.
- **Le bouton plein suit la phrase** : si elle dit de changer de SSD, il le fait. Un seul triangle orange par problème.
- **Échec dans la file** : « Ne pas formater » en tête, sur une ligne, puis les causes. Un bouton commun relance tout. Un fichier seul se relance depuis son menu, pas par un bouton sur chaque ligne.
- **Message** (`Notice`) : encadré avec icône. S'il dit plusieurs choses, une ligne par idée : la cause en titre, ce qui est en danger dans la couleur de l'alerte, la sortie en dernier. TalkBack ne lit de lui-même que les échecs et les réponses : trop d'annonces couvrent celle qui compte.
- **Confirmation brève** (`LocalSnackbar`) : au-dessus de l'action fixe, pour un geste déjà fait et sans suite (« Retiré de la file. Le fichier reste sur le SSD. »). Jamais pour une erreur ni pour une consigne.
- **État vide** (`EmptyState`) : une icône, ce qui manque, la première chose à faire. Le bouton fixe en bas fait cette chose. **Lecture** (`Loading`) : une phrase, pas un écran vide.
- **Feuille du bas** : une aide à consulter sans quitter l'écran (légende des voyants), avec un bouton « Fermer ».
- **Ligne cliquable** (`Modifier.line`, `FolderRow`) : sans cadre, avec une flèche quand elle ouvre autre chose.
- **Icône et texte** : l'icône a la hauteur de la ligne, à 8 dp du texte (`LeadIcon`, `ICON_GAP`), sur la première ligne s'il y en a plusieurs.
- **Précisions courtes** (`meta`) : sur une ligne, séparées par un point médian (« 08:12 · 270 Mo »).
- **Ligne d'état** (`StatusLine`) : icône et mot de la même couleur. Une phrase du moteur qui commence par « Ne pas formater » en devient toujours une (`MessageLines`).
- **Ligne à choisir** (`RadioLine`), **puce** (`ChoiceChip`) : la ligne choisie se voit au rond plein et au fond, la puce au fond, au trait et à la coche.
- **Confirmation** (`ConfirmDialog`) : seulement avant un geste sans retour. Le bouton plein est celui qui ne fait rien perdre (« Garder », « Continuer »).
- **Voyants** Carte, Disque et Cloud : signe et nom avec la couleur. Creux et gris quand il n'y a ni résultat ni copie : « ? » support non lu, trois points « pas encore copié ». Le clignotement s'arrête si les animations sont coupées dans Android.
- **Icônes** : lancement, logo ESAM sur glacier ; notification, patte seule, lisible à 24 dp.

## Vocabulaire

Un mot par chose, le même sur le texte et sur le bouton.

| Mot | Sens |
|---|---|
| carte, SSD, Drive | les trois supports. « Drive » sans article : « vers Drive », « dans Drive » |
| sauvegarde | la carte entière, vers le SSD et, au besoin, Drive |
| copie | le passage de la carte au SSD |
| envoi | le passage du SSD à Drive |
| Reprendre | continuer ce qui est en pause ou arrêté |
| Relancer | refaire ce qui a échoué |
| Mettre en pause, Arrêter | la pause se reprend où elle en était ; l'arrêt met fin au travail |
| Se connecter, Se reconnecter à Drive | première autorisation, autorisation à refaire |
| appuyez sur « ... » | le geste, suivi du nom exact du bouton |

Carte, Disque dur et Cloud titrent les trois supports dans les listes (« Disque » à côté d'un voyant, faute de place). Le nom du support choisi se lit dessous, sauf s'il répète le titre. Messages et boutons disent toujours « SSD » et « Drive ».

## Do's and Don'ts

- **Do** montrer « Ne pas formater » en premier, avant toute réussite.
- **Do** reprendre les phrases de sécurité du moteur mot pour mot.
- **Do** finir un message d'erreur par ce qu'il faut faire.
- **Do** ajouter à `ScreensTest` chaque nouvel état, en police agrandie et dans les deux thèmes.
- **Don't** mettre du vert sur ce qui n'est pas vérifié, même terminé.
- **Don't** montrer deux boutons pleins à la fois.
- **Don't** nommer dans un texte un bouton que l'écran ne montre pas, ni promettre un son quand les notifications sont coupées.
- **Don't** mettre un bouton gris sans écrire, à côté, ce qui manque.
- **Don't** écrire une couleur ou une taille en dur dans un écran : passer par `EsamColors` et `MaterialTheme.typography`.
- **Don't** annoncer que l'envoi suivra tant que Drive n'a pas répondu.
- **Don't** cacher dans une notification ou un détail replié ce qui demande un geste.
