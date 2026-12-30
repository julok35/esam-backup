# Appli Android, lots 2, 3 et 4 : essais sur le Galaxy S24 Ultra

> Point d'entrée des essais : [`android-essais-telephone.md`](android-essais-telephone.md).

- **Lot 2, envoyer** : dossiers complets du SSD vers Drive, avec file d'attente.
- **Lot 3, sauvegarder** : carte entière vers le SSD.
- **Lot 4, enchaîner** : « Sauvegarder et envoyer » en un seul lancement.

**Rien de ce qui suit n'est encore validé sur le téléphone.** Les tests automatiques couvrent la logique
(débranchements, reprises, doublons, SSD ou Drive plein, index abîmé) avec de faux supports et un faux Drive,
et l'ouverture des écrans sur un Android simulé. Ils ne disent rien du vrai hub, du vrai SSD, de l'écran
éteint pendant des heures, ni de Google.

Restent aussi à finir au [lot 1](android-lot-1-essais.md) : B4, B6, B7, A2 (point 2) et A3 à A9.

## Avant de commencer

- [ ] Installer la version `0.8.0-bilan`, signée avec la même clé, par-dessus la précédente.
- [ ] Utiliser une carte **dont les fichiers sont déjà copiés ailleurs**.
- [ ] **Ne pas formater la carte sur la foi de l'appli tant que tous ces essais ne sont pas réussis**, même si
      elle annonce deux copies vérifiées.

Quatre onglets en bas : **Carte** (sauvegarde), **Envoi** (Drive), **Fichiers** (contenu des trois supports),
**Historique** (résultats et journaux). La roue dentée ouvre les **Réglages** : SSD, compte Drive, et essais techniques du lot 1.

## Ergonomie

À faire dehors si possible, en plein jour, avec des gants fins.

| N° | Essai | Réussite si | Résultat et date |
|---|---|---|---|
| G1 | Brancher, puis débrancher la carte, écran **Carte** ouvert | La ligne « Carte » et le bouton du bas suivent en 3 secondes environ | |
| G2 | Brancher une carte jamais utilisée | On comprend sans aide qu'il faut toucher **Changer** | |
| G3 | De la carte branchée au lancement, d'une seule main | Moins d'une minute, sans chercher un bouton | |
| G4 | Saisir l'animal et la commune | Le clavier ne cache ni le champ, ni le bouton du bas | |
| G5 | Téléphone posé, lu à un mètre pendant la copie | Pourcentage et temps restant lisibles | |
| G6 | Temps restant annoncé au milieu d'une grosse carte | Proche du temps réel, sans sauts | |
| G7 | Lecture en plein soleil | Tous les textes lisibles. Sinon, noter lesquels | |
| G8 | Téléphone couché, puis police du téléphone au maximum | Rien de coupé, tout reste accessible | |
| G9 | Pendant une copie, ouvrir les autres onglets | Le rappel en bas montre l'avancement et ramène à la copie | |

## Lot 3 : onglet Carte

1. Choisir la carte, puis le SSD, comme au lot 1.
2. **Analyser la carte** : nombre de fichiers, volume, fichiers déjà sauvegardés.
3. Choisir une intervention proposée, ou en saisir une nouvelle, et le nom de l'appareil.
4. Couper **Envoyer aussi vers Drive**, appuyer sur **Sauvegarder**, et éteindre l'écran.

| N° | Essai | Réussite si | Résultat et date |
|---|---|---|---|
| S1 | Carte entière avec une vidéo de plus de 1 Go, écran éteint | « Copiée sur le SSD et vérifiée », tous les fichiers dans `ESAM/01 - Secours/<année>/<intervention>/<appareil>/`, vidéos en un seul fichier | |
| S2 | Même carte relancée | « Rien de nouveau », en quelques secondes, et carte reconnue par son nom | |
| S3 | Ajouter une vidéo sur la carte, relancer | Seule la nouvelle vidéo est copiée | |
| S4 | Débrancher la carte pendant la copie, attendre le son, rebrancher | Reprise **toute seule**, rien de recopié, bilan complet, aucun fichier vide | |
| S5 (SSD sans données uniques) | Même chose avec le SSD | Idem. Aucun fichier `.esam-partiel` ne reste à la fin | |
| S6 | **Arrêter la sauvegarde**, puis **Reprendre la sauvegarde** | La suite est copiée, sans recommencer | |
| S7 | SSD déjà rempli par l'appli web | Les fichiers déjà présents sont reconnus | |
| S8 | Choisir la carte à la place du SSD, et l'inverse | Refus, ou question à laquelle répondre **Non** | |
| S9 | Comparer la carte avant et après, sur un ordinateur | Aucun fichier modifié | |
| S10 | Comparer les fichiers déjà présents sur le SSD | Aucun changement en dehors du nouveau dossier et de `ESAM/_systeme/` | |

**Par quoi commencer ?** (sous l'appareil, une ligne à toucher pour l'ouvrir) : plus anciens ou plus récents d'abord, puis, si on le veut, vidéos,
photos, et caméras Écran (S), Thermique (T), Zoom (Z), Grand angle (W). Seuls les choix présents sur la carte sont
proposés. Le reste de la carte est toujours copié ensuite.

| N° | Essai | Réussite si | Résultat et date |
|---|---|---|---|
| O1 | « Les plus récents d'abord » | La dernière vidéo filmée est copiée en premier | |
| O2 | « Vidéos » et « Thermique (T) » | Les vidéos `_T` d'abord, puis tout le reste. Bilan complet | |
| O3 | Comparer les caméras proposées avec les fichiers de la carte | Aucune ne manque, y compris Écran | |
| O4 | **Arrêter la sauvegarde**, puis **Reprendre la sauvegarde** | Le même ordre continue | |

Noter la vitesse moyenne de copie : l'objectif est 80 % de la vitesse de lecture de la carte.

## Lot 2 : onglet Envoi

Commencer dans un dossier de test du Drive. L'appli ne voit que les dossiers qu'elle a créés : une
intervention créée à la main dans Google Drive n'apparaît pas dans la liste.

1. Se connecter si besoin, puis **Choisir quoi envoyer** : l'année la plus récente s'ouvre.
2. Cocher un dossier complet, **Continuer avec 1 élément**, vérifier le nombre et le volume.
3. **Choisir où l'envoyer**, au besoin **Nouvelle intervention** ou **Nouveau dossier** (par exemple `Jour3`), puis **Envoyer ici**.

| N° | Essai | Réussite si | Résultat et date |
|---|---|---|---|
| E1 | Dossier avec des sous-dossiers | Même arborescence dans Drive, tout « Envoyé et vérifié » | |
| E2 | Créer une intervention, puis un sous-dossier `Jour3` | Visibles dans Google Drive au bon endroit | |
| E3 | Envoi d'au moins 40 Go, écran éteint | Terminé sans intervention | |
| E4 | Mode avion 5 minutes | Reprise seule, sans repartir de zéro | |
| E5 | Débrancher le SSD en plein fichier, puis le rebrancher | Son et message, puis reprise seule | |
| E6 | Redémarrer le téléphone pendant l'envoi, le déverrouiller | File intacte. L'envoi repart seul, ou avec **Reprendre l'envoi** | |
| E7 | Même dossier relancé dans la même intervention | « Déjà dans Drive », aucun doublon | |
| E8 | **Mettre en pause**, puis **Reprendre l'envoi** | Reprise au bon endroit | |
| E9 | Pourcentage total pendant E1 et E4 | Toujours croissant et cohérent | |
| E10 | Comparer avec l'appli Google Drive, même lieu, même réseau | Au moins aussi rapide | |

## Lot 4 : tout en un

Onglet **Carte**, **Analyser la carte**, **Sauvegarder et envoyer**, puis verrouiller le téléphone.

| N° | Essai | Réussite si | Résultat et date |
|---|---|---|---|
| T1 | Une carte complète, sans rien toucher ensuite | Son à la fin de la copie (carte retirable, à l'arrêt), puis bilan « N sauvegardés et vérifiés, N envoyés et vérifiés, 0 échec » | |
| T2 | Lancer sans réseau, puis retrouver le Wi-Fi | La copie se termine, puis l'envoi part seul | |
| T3 | Fermer l'appli depuis les applis récentes pendant la copie | Copie et envoi continuent, ou **Reprendre la sauvegarde** suffit | |
| T4 | Pendant un gros envoi, sauvegarder une deuxième carte | L'envoi s'arrête, la copie passe d'abord, l'envoi reprend ensuite | |
| T5 | Retirer un fichier de la file avant la fin | « Ne pas formater » reste affiché | |

Même parcours, en activant **Envoyer chaque fichier dès qu'il est copié** :

| N° | Essai | Réussite si | Résultat et date |
|---|---|---|---|
| P1 | Une carte complète, écran éteint | L'envoi démarre après le premier fichier vérifié, et le bilan final est le même que T1 | |
| P2 | Même carte, même connexion, avec puis sans l'option (nouvelle intervention à chaque fois) | Noter les deux vitesses de copie et les deux durées totales : l'option vaut le coup si le total baisse | |
| P3 | Débrancher la carte pendant la copie | L'envoi continue avec ce qui est déjà copié, puis la copie reprend toute seule | |
| P4 (SSD sans données uniques) | Débrancher le SSD pendant les deux | Copie et envoi attendent, puis reprennent tous les deux | |
| P5 | **Arrêter la sauvegarde**, puis **Reprendre la sauvegarde** | Les fichiers déjà copiés partent quand même. Aucun doublon dans Drive | |
| P6 | Onglet **Envoi**, **Mettre en pause** pendant la copie, puis **Reprendre l'envoi** | La copie n'est pas touchée, l'envoi repart | |
| P7 | **Vider la file** pendant la copie | La copie va au bout, plus rien ne part, et « Ne pas formater » reste affiché | |
| P8 | Téléphone chaud, fin d'une longue carte | Pas d'arrêt par Android. Noter la température affichée | |

## Onglet Fichiers

Choisir un des trois supports en haut, puis ouvrir ses dossiers. Un appui sur un fichier explique ses trois voyants.

| Voyant | Sens |
|---|---|
| Vert | Présent et conforme |
| Gris, trois points | Pas encore copié ou envoyé : aucune copie n'existe là |
| Rouge | Pas présent, alors qu'il devrait y être. Avec « ! » : présent, mais différent de l'original |
| Orange, clignotant lent | Copie ou envoi en cours |
| Orange et vert, en alternance | Contrôle de conformité en cours |
| Orange fixe | Présent, mais conformité jamais contrôlée (par exemple un fichier copié à la main) |
| Gris, « ? » | Support débranché, ou Drive non lu : l'appli ne sait pas |

| N° | Essai | Réussite si | Résultat et date |
|---|---|---|---|
| F1 | Ouvrir l'onglet, carte et SSD branchés | « Carte », « Disque dur » et « Cloud » suivis du nom de chaque support | |
| F2 | Parcourir la carte, le SSD, puis Drive | Mêmes dossiers et fichiers que dans l'appli Fichiers du téléphone et dans Drive (envois de l'appli seulement) | |
| F3 | Fichier sauvegardé et envoyé, vu depuis chacun des trois | Trois voyants verts | |
| F4 | Pendant une sauvegarde, regarder la carte | Voyant Disque du fichier en cours : orange clignotant, puis orange et vert, puis vert | |
| F5 | Pendant un envoi, regarder la carte ou le SSD | Même chose pour le voyant Cloud | |
| F6 | Débrancher la carte, puis le SSD | Voyants gris en quelques secondes, jamais rouges. Retour à la normale au rebranchement | |
| F7 | Mode avion, puis **Actualiser** | Voyant Cloud gris, avec un message clair | |
| F8 | Supprimer un fichier d'essai dans Google Drive, puis **Actualiser** | Voyant Cloud rouge | |

Après chaque essai raté : onglet **Historique**, toucher la ligne, **Partager le journal**.

## Limites connues

- Onglet Fichiers : sur Drive, l'appli ne voit que ses propres envois. Un rush envoyé avec l'appli Google Drive a donc
  un voyant Cloud « pas encore copié » ou rouge. De même, un fichier copié à la main sur le SSD n'est pas reconnu depuis la carte.
- Envoyer pendant la copie peut la ralentir, car la carte et le SSD partagent le hub : l'option est donc coupée
  au départ, puis l'appli garde le dernier choix. À trancher avec l'essai P2.
- L'ordre choisi vaut pour l'onglet **Carte** et l'envoi qui suit, pas pour un envoi lancé depuis l'onglet
  **Envoi** : sur le SSD, la date d'un fichier est celle de sa copie, pas celle du tournage.
- La caméra est lue dans le nom donné par le drone (`DJI_..._T.MP4`). Un fichier renommé n'est pas reconnu : il
  est copié avec le reste.
- Un support absent plus de 30 minutes met le travail en attente : il faut alors appuyer sur **Reprendre la sauvegarde**
  ou **Reprendre l'envoi**.
- Android limite la copie à 6 heures par jour en arrière-plan.
- Pour une carte sauvegardée puis envoyée par l'onglet **Envoi**, le bilan ne le sait pas : analyser de nouveau la
  carte et toucher **Envoyer N fichiers vers Drive**. Rien n'est recopié ni renvoyé, et le bilan se complète.
