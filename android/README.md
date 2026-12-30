# ESAM Sauvegarde, appli Android

Lots 1 à 5 du [cahier des charges](../CAHIER-DES-CHARGES.md) : essais de faisabilité, envoi vers Drive,
sauvegarde d'une carte, enchaînement des deux, rangement dans Drive. Essais, point d'entrée :
[fiche d'essais](../docs/android-essais-telephone.md) (puis [lot 1](../docs/android-lot-1-essais.md),
[lots 2 à 4](../docs/android-lots-2-3-4-essais.md) et [lot 5](../docs/android-lot-5-essais.md)). [Fiche d'usage](../docs/android-fiche-usage.md),
[notes de version](CHANGELOG.md). Rien de la version `0.9.1-lot5` n'est validé sur un téléphone.

| Dossier | Contenu |
|---|---|
| `core/` | Logique sans Android, testée en JVM : `storage` (contrats), `copy` (copie et relecture), `drive` (client et envoi avec reprise), `metrics` (vitesse), `journal`, `naming`, `index` et `card` (règles de l'appli web, mêmes cas de test), `queue` (file d'envoi), `backup` (carte entière, ordre de copie, bilan), `presence` (voyants SD, SSD et Cloud de chaque fichier) |
| `app/backup` | Sauvegarde : carte et SSD vus à travers Android, déroulement (`BackupJob`), mise en file des fichiers vérifiés (`QueueFeeder`), écran, choix de l'ordre (`OrderSection`) |
| `app/send` | Envoi : file en base (Room), transfert lancé par l'utilisateur, lien avec la copie en cours (`QueueFeed`), écrans |
| `app/desk` | Rangement dans Drive : favoris, recherche, renommer, déplacer, corbeille. Seulement les fichiers envoyés par l'appli |
| `app/files` | Onglet Fichiers : noms des trois supports, contenu, voyants. Lecture seule |
| `app/copy` | Essai B, service `dataSync` de toutes les copies, et lignes des trois supports dans les écrans : accès à la carte (lecture seule) et au SSD (ajout seulement) |
| `app/drive` | Essai A : autorisation Google, transfert lancé par l'utilisateur |
| `app/run` | Travail en cours, notifications, état du téléphone, journaux |
| `app/ui` | Navigation, cadre des écrans, couleurs et tailles, éléments communs, historique, réglages |

Les règles de sécurité sont portées par les types de `core/storage/Storage.kt` : la carte n'a aucune
méthode d'écriture, le SSD ne sait que créer du neuf, seul un fichier tout juste créé peut être abandonné.

Repères : le bilan d'une carte est calculé par `core/backup/CardBalance.kt` (fiches dans `CardBook.kt`) ; la carte
branchée en ce moment est suivie par `BackupModel` (`PluggedCard`), et seule elle peut être dite formatable. Le
contrôle avant de partir est `app/send/SendCheck.kt`.

## Compiler

Java 21 et le SDK Android (`platforms;android-37.1`, `build-tools;37.0.0`), avec `ANDROID_HOME` défini.

```
./gradlew :core:test :app:testDebugUnitTest :app:assembleDebug :app:lintDebug
```

Voir les écrans sans téléphone : les classes `...ScreensTest` et `FilesTest` parcourent l'appli avec des supports simulés et gardent une image de
chaque écran, si un dossier est donné.

```
ESAM_CAPTURES=/chemin/du/dossier ./gradlew :app:testDebugUnitTest --tests '*ScreensTest*' --tests '*FilesTest*'
```

Version signée : `ESAM_KEYSTORE_PROPERTIES=<fichier hors du dépôt> ./gradlew :app:assembleRelease`. Ce fichier
donne `storeFile`, `storePassword`, `keyAlias` et `keyPassword`. **Jamais de clé ni de mot de passe dans le
dépôt, qui est public.**

Les tests d'écran partent d'une appli remise à neuf par la règle `FreshApp`
(`app/src/test/kotlin/fr/julok/esamsauvegarde/FreshApp.kt`) : elle nomme les champs qu'elle vide.

## Choix des écrans

- Quatre onglets en bas (Carte, Envoi, Fichiers, Historique). Ce qui se règle une fois, et les essais du lot 1, sont derrière
  la roue dentée.
- Un seul bouton plein par écran, toujours visible en bas (`ScreenFrame`). Il dit l'étape suivante, ou ce qui
  manque : « Branchez la carte ».
- La présence de la carte et du SSD est regardée toutes les 3 secondes tant que l'écran est ouvert et que rien ne
  travaille.
- Le vert ne sert qu'à une réussite prouvée, l'orange à ce qui demande une action. Une icône et un mot
  accompagnent toujours la couleur.
- Icônes : Material Icons de Google (licence Apache 2.0), copiées une à une dans `res/drawable` plutôt que
  d'ajouter une dépendance.

## Choix du lot 5

- Mise à la corbeille : la copie est retirée du bilan de la carte **avant** la demande à Google (`backup/Withdrawn.kt`).
  Si l'appli s'arrête entre les deux, le bilan annonce une copie de moins, jamais une de trop. Refusée sans le SSD de la
  carte ou sans la file d'envoi : une fiche ou un envoi arrivé rendrait plus tard la copie perdue.
- Dossier ou fichier d'arrivée perdu : `FolderState.losesCopies` et `DriveException.isNotFound` décident seuls ce qui retire une
  copie ; tout passe par `noticeGone`. « Vider la file » garde les arrivées dans la table `past` (`PastArrival`), avec leurs
  identifiants Drive : privée, jamais dans un journal. Elle ne sert qu'à décompter, jamais à compter.
- Un fichier déplacé porte une note avec son premier dossier : renvoyé, il est reconnu au lieu d'arriver en double.
- Un rangement et un travail (copie, envoi) ne se croisent jamais : `RunHub.whileIdle`.
- Un favori se choisit dans l'écran de Google, le seul moyen de donner accès à un dossier créé par un autre sans
  demander l'accès complet au Drive.
- Matériel comparé d'après le nom que le lecteur et le SSD donnent d'eux-mêmes en USB, sans numéro de série.

## Choix des lots 2 à 4

- La file d'envoi est dans une base Room, hors de toute sauvegarde d'Android : elle contient les adresses
  d'envoi données par Google. Room et KSP ne servent qu'à elle.
- Un seul travail à la fois (`RunHub`) : la copie passe avant l'envoi, qui s'arrête puis reprend. Seule
  exception, au choix de Julok : l'envoi des fichiers d'une carte pendant sa propre copie.
- L'ordre de copie (`core/backup/CopyOrder.kt`) est une priorité, jamais un filtre : toute la carte est copiée,
  sinon « carte complète » et « deux copies » ne voudraient plus rien dire. L'envoi suit le même ordre.
- Pendant la copie, un fichier n'entre dans la file qu'une fois relu sur le SSD. Tous rejoignent le même lot,
  noté dès le premier : une reprise le complète. « Vider la file » pendant la copie annule l'envoi de la carte.
- L'envoi enchaîné est confié à Android dès l'appui sur « Sauvegarder et envoyer », seul moment où l'appli est visible à coup
  sûr. Il attend dans son propre service la fin de la copie, ou son premier fichier vérifié.
- Avant chaque copie, son nom provisoire est noté sur le téléphone (`BackupMemory`) : après une coupure, seuls
  ces fichiers-là peuvent être effacés du SSD.
- Le format des fiches de cartes (`ESAM/_systeme/cartes.json`) est propre à l'appli Android.

## Choix de l'onglet Fichiers

- Le vert exige une empreinte identique (`core/presence/PresenceBook.kt`). « Même nom, même taille » reste orange
  fixe, et un support qui ne répond pas donne un voyant gris, jamais rouge.
- Rouge ou neutre : neutre si la carte n'a aucune copie dans l'index de ce SSD, ou si sa sauvegarde est en cours. Dans
  Drive, neutre si ni la file, ni les fiches des cartes, ni un homonyme dans Drive ne parlent d'un envoi. Index ou
  fiches illisibles : la croix rouge reste.
- Drive est lu en une seule recherche : avec `drive.file`, elle ne rend que les fichiers de l'appli. Le SSD est lu
  dossier par dossier, avec son index ; la carte, en entier.
- Le nom des supports est celui du volume donné par Android, gardé sur le téléphone pour l'afficher débranché.
- Animations coupées dans Android : un voyant qui devrait clignoter reste orange, jamais vert.

## Choix du lot 1

- L'essai A n'a qu'un transfert à la fois, dont l'état tient dans un petit fichier privé.
- La copie porte un nom provisoire `.esam-partiel` jusqu'à la fin de la relecture : un fichier coupé net ne
  peut pas passer pour une vidéo complète.
- La relecture demande au système de contourner sa mémoire (`O_DIRECT`), et surtout compte les octets venus
  du support (`/proc/thread-self/io`). Sans cette preuve, l'appli n'annonce pas de réussite.
