# Critique indépendante des écrans Android

- **Date :** 30 décembre 2026, version `0.8.0-bilan`, commit `64ab060`.
- **Outil :** skill `impeccable`, réellement lancé : lanceur oui, `context` oui, `critique` oui, `audit` oui (version pour appli native).
- **Méthode de la critique :** `Method: design review only (detector not applicable, native platform)`. Le
  détecteur automatique ne lit que des pages web : tout vient de la lecture des images et du code.
- **Preuves : 129 images produites par les tests, pas par un téléphone.** Toutes ont été regardées. Commande :
  `:app:testDebugUnitTest --tests '*ScreensTest*' --tests '*FilesTest*'`, réussie.
- **Rien n'a été corrigé.** Les notes précédentes (34/40 et 18/20) n'ont pas servi de point de départ.
- **Usage jugé :** fin d'intervention, dehors ou en voiture arrêtée, une main, fatigue, froid, plein soleil ou nuit.

## Résumé

| | Note | Niveau |
|---|---|---|
| Critique | **29/40** | Bon |
| Audit technique | **16/20** | Bon |

Les écrans de décision sont bons : la réponse « peut-on formater ? » se lit d'abord, et le vert n'autorise à formater
qu'après relecture de la carte branchée. **Aucune image ne donne à tort l'autorisation de formater.** Les défauts
graves sont ailleurs : trois endroits où un vert ou une alerte voisine dit autre chose que la réponse principale.

**3 constats P0, 11 constats P1, 14 constats P2.** L'audit ajoute 2 points P2 et 1 point P3.

## 1. Notes de la critique

| # | Critère | Note /4 | Ce qui coûte des points |
|---|---|---|---|
| 1 | État visible | 3 | « Carte pas encore lue » pendant que l'appli la lit (P1-1) |
| 2 | Langage de l'utilisateur | 3 | « Source originelle », « Stockage temporaire », jargon des essais |
| 3 | Contrôle et retour | 3 | Changer de dossier perdu oblige à « Vider la file » |
| 4 | Cohérence | 2 | Rouge et vert ensemble, bouton plein qui change de rôle, « relancez » sans bouton de ce nom |
| 5 | Prévention des erreurs | 3 | « Oui, c'est le SSD » est le bouton mis en avant |
| 6 | Reconnaître plutôt que se souvenir | 3 | La consigne « Ne pas formater » disparaît de l'onglet Envoi à la réouverture |
| 7 | Rapidité d'usage | 3 | Bon enchaînement, mais « Relancer tous les échecs » est loin en bas |
| 8 | Sobriété | 3 | Deux blocs d'alerte à la suite sur certains écrans |
| 9 | Sortir d'une erreur | 3 | Causes et conseils très bons, mais le bouton ne suit pas toujours le conseil |
| 10 | Aide | 3 | Aide en place, sauf dans les essais techniques |
| | **Total** | **29/40** | **Bon** (28 à 35) |

**Identité :** réussie. Le bandeau, les grands titres et le bloc de réponse sont propres à l'ESAM et à cet usage.
Contrôle automatique : `not applicable (native platform)`.

**Charge mentale : modérée, 2 points manqués sur 8.** Hiérarchie (deux alertes en concurrence dans `dur-question-ssd`)
et mémoire (se rappeler quel onglet ou quel bouton correspond à « relancez »).

**Parcours ressenti :** début clair, copie rassurante, très bonne fin quand tout est vert. Le creux est l'attente entre
les deux copies : c'est là que se trouvent les messages mélangés.

**Trois profils :**

- **Julien, fatigué, de nuit, une main :** boutons fixes en bas, grands et stables. Risque : lire la couleur avant le
  texte, donc P0-1, P0-2 et P1-3.
- **Un autre bénévole, première fois :** comprend « Ne pas formater ». Bute sur « Source originelle », sur
  « Analyser la carte » alors que la lecture est déjà en cours, et sur les noms du type « 5678-EF00 ».
- **Une personne qui voit mal, très grande police :** aucun texte coupé vu. Le bloc de réponse peut remplir l'écran et
  repousser l'avancement plus bas (`raccord-16-police-2`).

## 2. Constats P0 : rassure ou inquiète à tort

Chemins des fichiers : `android/app/src/main/kotlin/fr/julok/esamsauvegarde/`, sauf mention contraire.

### P0-1. Bloc rouge et bloc vert l'un sous l'autre dans l'onglet Envoi

- **Images :** `envoi-abime`, `envoi-abime-police-2`.
- **Vu :** en rouge « Un fichier abîmé est resté dans Drive. », puis juste dessous, en vert « Tout est arrivé et vérifié. »
- **Problème :** les deux phrases sont vraies, mais ensemble elles se contredisent. Le rouge inquiète alors que le bon
  fichier est arrivé. Le vert fait oublier qu'un fichier est encore à supprimer.
- **Cause :** le groupe « abîmé » n'a pas de fichier rattaché. `Finished` ne trouve donc aucun échec et choisit le vert.
- **Correction, quand rien d'autre n'a échoué :** un seul bloc orange, sans bloc vert. Titre : « Vos fichiers sont
  arrivés. Un fichier est à supprimer dans Drive. » Texte : « Supprimez « X » : il est abîmé. Gardez « Y » : c'est le bon. »
  S'il reste des échecs, garder le bloc actuel.
- **Fichiers :** `send/SendScreen.kt` (`QueueList`, `Finished`), `send/SendStatus.kt` (`failureGroups`), et
  `android/core/.../core/queue/QueueRunner.kt` (`damagedInDrive`) pour la phrase.

### P0-2. « Réussi et vérifié » en vert pour une carte qui n'a qu'une copie

- **Images :** `clair-5-historique`, `historique`, `raccord-14-historique`. Même titre dans la notification de fin,
  constaté dans le code seulement.
- **Vu :** « Sauvegarde de la carte », coche verte, « Réussi et vérifié ». Rien ne dit qu'il n'y a qu'une copie.
- **Problème :** c'est le résultat le plus rassurant de l'appli, montré alors que la carte ne doit pas être formatée.
  La notification est souvent le premier résultat lu, téléphone verrouillé : « Ne pas formater » arrive en fin de
  texte et peut être caché tant qu'elle est repliée.
- **Correction de l'historique, pour une sauvegarde de carte :** « Copiée sur le SSD et vérifiée », en couleur neutre.
- **Correction de la notification :** titre « Copie sur le SSD terminée. Ne pas formater. » S'il est établi à cet instant
  que Drive a tout confirmé : « Deux copies vérifiées. Ouvrez l'appli avant de formater. »
- **Fichiers :** `run/RunTexts.kt` (`outcomeLabel`), `run/RunNotifications.kt` (`finished`), `ui/HistoryScreen.kt`.

### P0-3. « Carte jamais sauvegardée » au-dessus de sa propre sauvegarde

- **Image :** `carte-7-bilan`. **Situation fabriquée par le test**, mais possible d'après le code : brancher la
  carte avec un autre SSD que celui de la sauvegarde.
- **Vu :** « NE PAS FORMATER. Carte jamais sauvegardée. », puis « Dernière sauvegarde », coche verte, « SSD : 84 fichiers
  vérifiés ». Le titre ne parle pas d'une autre carte.
- **Problème :** la consigne est la bonne, sa raison est fausse. On peut croire la sauvegarde perdue et tout refaire, ou
  croire la ligne verte. L'appli sait seulement que rien n'est sur le SSD branché.
- **Correction, si la carte est celle de la dernière sauvegarde :** « Ne pas formater : ses fichiers ne sont pas sur le SSD
  branché. Branchez celui de la dernière sauvegarde. » Retirer aussi le vert de la dernière sauvegarde.
  Pour toute autre carte : « Ne pas formater : aucun fichier de cette carte n'est sur ce SSD. »
- **Fichiers :** `backup/BackupScreen.kt` (`LastBackup`, `reached`), `backup/BackupModel.kt` (`PluggedCard.Known`) et
  `android/core/.../core/backup/CardBalance.kt` (`NEVER_SAVED`).

## 3. Constats P1 : gêne réelle sur le terrain

### P1-1. « Carte pas encore lue » ressemble à un verdict

- **Images :** `carte-1-prete`, `clair-1-bilan`, `paysage-bilan`, `envoi-reprise-1-rappel`, `dur-noms-longs`.
- **Vu et problème :** l'appli lit déjà la carte, mais rien ne le montre. Le bouton « Analyser la carte » paraît
  obligatoire pour obtenir la réponse. Le message revient à chaque retour sur l'écran.
- **Correction :** « Ne pas formater : lecture de la carte en cours. » avec un signe d'activité. Si la lecture n'est pas
  lancée : « Ne pas formater : appuyez sur « Analyser la carte ». »
- **Fichiers :** `backup/BackupModel.kt` (`PluggedCard.advice`), `backup/CardVerdict.kt`.

### P1-2. Le bouton mis en avant fait écrire sur un support douteux

- **Image :** `dur-question-ssd`.
- **Vu :** « Est-ce bien le SSD, et non une carte mémoire ? » Bouton plein : « Oui, c'est le SSD ». Un second bloc orange,
  « Ne pas formater », suit aussitôt.
- **Problème :** un appui par habitude peut faire écrire sur une carte. Partout ailleurs, le bouton plein des
  confirmations est le choix prudent.
- **Correction :** bouton plein « Choisir un autre support », bouton contour « C'est le SSD, écrire dessus ». Masquer
  « Ne pas formater » tant que la question est posée.
- **Fichiers :** `copy/SupportLines.kt` (`SsdAnswers`), `backup/BackupScreen.kt` (`showsVerdict`).

### P1-3. « Vous pouvez partir » avec un panneau d'alerte

- **Image :** `raccord-10-depart-avertissement`.
- **Vu :** grand titre positif en orange avec un triangle. Plus bas, « L'envoi suivra tout seul », alors que le bloc
  dit qu'il attendra le Wi-Fi.
- **Problème :** la couleur dit non, le titre dit oui. En partant, on ne sait pas si l'envoi va se faire.
- **Correction :** titre « Vous pouvez partir, sans envoi pour l'instant », bloc neutre, puis « L'envoi partira au retour
  du Wi-Fi. » Enlever « L'envoi suivra tout seul » dans ce cas. Garder l'orange quand Google ne répond pas, avec le
  titre « Départ possible, envoi non garanti ».
- **Fichiers :** `backup/DepartureNotice.kt`, `backup/BackupScreen.kt`.

### P1-4. Le conseil envoie dans l'onglet Carte, le bouton ailleurs

- **Image :** `envoi-recopier`.
- **Vu :** « Refaites la sauvegarde de cette carte dans l'onglet Carte. » Bouton plein : « Choisir quoi envoyer ».
- **Problème :** le seul grand bouton mène à l'action que le texte déclare inutile.
- **Correction :** bouton plein « Ouvrir l'onglet Carte ». « Choisir quoi envoyer » passe en second.
- **Fichier :** `send/SendScreen.kt` (`QueueActions`).

### P1-5. « Ne pas formater » disparaît après réouverture

- **Images :** `envoi-bilan-1-rouvert`, `double-police-3-file`, `envoi-echecs-1-haut`.
- **Vu :** « Envoi terminé, mais incomplet. » Avant fermeture, le même bilan donnait la consigne.
- **Problème :** l'onglet dit qu'il manque des fichiers dans Drive, sans dire ce que cela change pour la carte.
  Certaines causes disent « Gardez la carte », d'autres non.
- **Correction :** « Envoi terminé, mais incomplet. Ne pas formater la carte : des fichiers ne sont pas dans Drive. »
- **Fichier :** `send/SendScreen.kt` (`Finished`).

### P1-6. « Tout est arrivé et vérifié » ne dit pas de quoi il parle

- **Images :** bilan vert de l'onglet Envoi, dont `envoi-abime`.
- **Problème :** « tout » désigne la file d'envoi, pas la carte. Un seul fichier choisi à la main donne la même phrase.
- **Correction :** « Les fichiers de cette liste sont arrivés et vérifiés. Avant de formater une carte, regardez
  l'onglet Carte. »
- **Fichier :** `send/SendScreen.kt` (`Finished`).

### P1-7. Il manque une copie, et le seul bouton est « Fermer »

- **Images :** `dur-deja-sauvegardee`, et `raccord-21-fiches-illisibles-rien` où le texte dit de se connecter à Drive.
- **Vu :** « 84 fichiers n'ont qu'une copie vérifiée, sur le SSD », puis « Fermer ».
- **Problème :** l'écran pose un problème sans donner la suite.
- **Correction :** si Drive n'est pas connecté, bouton plein « Se connecter à Drive ». Sinon, texte « Pour la deuxième
  copie, envoyez ces fichiers depuis l'onglet Envoi. » et bouton « Ouvrir l'onglet Envoi ». « Fermer » passe en second.
- **Fichier :** `backup/NothingNewScreen.kt`.

### P1-8. « Puis relancez » sans bouton de ce nom

- **Image :** `dur-incomplete`. Les nombres différents (1, 3, 81 et 40 sur 84) sont des valeurs de test, pas un défaut établi.
- **Vu :** « Nettoyez les contacts de la carte, puis relancez. » Bouton : « Analyser la carte ». Une ligne voisine
  parle de « relancer dans l'onglet Envoi ».
- **Problème :** « relancez » désigne deux gestes dans deux onglets.
- **Correction, pour la carte :** « Nettoyez les contacts de la carte, rebranchez-la, puis appuyez sur « Analyser la carte ». »
- **Fichier :** `android/core/.../core/backup/BackupRunner.kt` (`UNREADABLE`, `NO_SPACE`, `UNPLUGS`).

### P1-9. SSD plein : bouton éteint sans dire quoi faire

- **Image :** `dur-ssd-plein`.
- **Vu :** « Sauvegarder » est éteint. L'explication est dans la page, pas sur le bouton.
- **Problème :** l'accueil dit ce qui manque sur le bouton lui-même. Ici, cette bonne règle n'est pas suivie.
- **Correction :** texte du bouton éteint « Pas assez de place sur le SSD », et bouton contour « Choisir un autre SSD ».
- **Fichier :** `backup/PreparedScreen.kt`.

### P1-10. Dossier Drive disparu : la seule autre sortie fait peur

- **Images :** `envoi-dossier-perdu-1`, `envoi-dossier-perdu-2`, `envoi-dossier-perdu-3`.
- **Vu :** long texte. Bouton plein « Reprendre l'envoi », inutile tant que Drive n'est pas réparé. Pour changer de
  dossier, il faut « Vider la file » puis tout choisir de nouveau.
- **Problème :** vider la file ressemble à une suppression et fait perdre la sélection.
- **Correction :** bouton plein « Choisir un autre dossier », en gardant les fichiers de la liste. En attendant :
  « Vider la file n'efface aucun fichier. Il faudra choisir de nouveau quoi envoyer. »
- **Fichiers :** `send/SendScreen.kt`, `android/core/.../core/queue/Destination.kt` (`ELSEWHERE`).

### P1-11. Des coches vertes restent quand rien n'est relu

- **Images :** `raccord-3-sans-ssd`. À relier à `carte-8-deux-copies`.
- **Vu :** sans SSD branché, les lignes SSD et Drive de la dernière sauvegarde sont vertes sous « Ne pas formater ».
  Dans l'écran vert, rien ne dit que « vérifié » dans Drive date du jour de l'envoi.
- **Problème :** le vert veut dire tantôt « vrai maintenant », tantôt « vrai ce jour-là ». L'appli n'interroge pas Drive de
  nouveau : un fichier supprimé ensuite dans Drive ne se voit pas (limite déjà notée dans l'état du cahier des charges).
- **Correction :** lignes neutres hors relecture, titre « Au moment de la sauvegarde ». Sous l'autorisation :
  « Drive : vérifié au moment de l'envoi. »
- **Fichiers :** `backup/BackupScreen.kt` (`reached`, `LastBackup`), `android/core/.../core/backup/CardBalance.kt`.

## 4. Constats P2 : finition

| # | Écran et image | Vu et gêne | Correction | Fichier |
|---|---|---|---|---|
| 1 | Carte, `carte-1-prete` | « Source originelle », « Stockage temporaire », « Stockage définitif » : trois termes de plus pour carte, SSD et Drive | « Carte à sauvegarder », « Copie 1 : SSD », « Copie 2 : Drive » | `files/SupportNames.kt`, `copy/SupportLines.kt` |
| 2 | Carte, `carte-8-deux-copies` | Bouton plein « Analyser la carte » alors que tout est fini | Bouton contour « Analyser de nouveau » | `backup/BackupScreen.kt` |
| 3 | Carte, `dur-question-ssd` | « Pas encore connecté : voir l'onglet Envoi » ne se touche pas | Ligne qui ouvre l'onglet Envoi | `copy/SupportLines.kt` |
| 4 | Carte, `raccord-1-autre-carte` | Nom « 5678-EF00 » incompréhensible | « Carte sans nom (5678-EF00) » | `backup/CardVerdict.kt` |
| 5 | Carte analysée, `carte-2-analysee`, `raccord-7-analyse` | « Nouvelle intervention » choisie d'office même si un dossier du même jour existe | Avant de choisir : « Un dossier existe déjà pour ce jour. Même intervention ? » | `backup/PreparedScreen.kt` |
| 6 | Carte analysée, `dur-deja-sauvegardee` | Le contrôle « Comparez avec l'appareil » est en gris | Couleur du texte principal | `backup/PreparedScreen.kt` |
| 7 | Envoi, `envoi-cours-3-ssd` | « En pause » pour un SSD débranché, à côté d'un bouton « Mettre en pause » | « SSD débranché » | `send/SendScreen.kt`, `send/QueueHeader.kt` |
| 8 | Envoi, `envoi-dix-mille` | Un gros « Relancer » par fichier, le bouton commun après toutes les causes | Bouton commun en tête des échecs | `send/SendScreen.kt` |
| 9 | Envoi, `envoi-abime` | Guillemet fermant seul à la ligne, « Vider la file » décalé à droite | Espace insécable avant le guillemet, même bord gauche | `send/QueueHeader.kt`, `send/SendScreen.kt` |
| 10 | Fichiers, `fichiers-2-voyants` | Croix rouge « absent du SSD » avant toute sauvegarde : situation normale | Signe neutre « pas encore copié » | `files/PresenceLights.kt`, `files/FilesScreen.kt` |
| 11 | Fichiers, `fichiers-2-voyants` | Le choix du support garde une grande place dans les sous-dossiers | Une seule ligne une fois dans un dossier | `files/FilesScreen.kt` |
| 12 | Essais techniques, `essais`, `essais-drive` | « Essai B » avant « Essai A », « jeton », plusieurs boutons pleins, bouton éteint sans raison | A avant B, phrase d'intention par essai, un seul bouton plein, raison sous le bouton éteint | `copy/CopyScreen.kt`, `drive/DriveScreen.kt` |
| 13 | Réglages, `reglages` | Rien sur les notifications ni la batterie, alors que la fin de copie en dépend | Ligne « Notifications : autorisées » ou « Notifications coupées : à autoriser » | `ui/SettingsScreen.kt` |
| 14 | Barre du bas, toutes | « Historique » touche presque le bord | Libellé « Journal », ou marge à droite | `ui/EsamRoot.kt` |

## 5. Audit technique

**Verdict de conformité : réussi.** C'est une vraie appli Android : barre de navigation, rail sur téléphone couché,
retour système, sélecteurs Android, thèmes clair et sombre. Rien n'évoque un site web emballé.

| # | Dimension | Note /4 | Constat principal |
|---|---|---|---|
| 1 | Accessibilité | 3 | Zones d'appui de 48 dp contrôlées par les tests, titres et annonces déclarés. TalkBack jamais essayé |
| 2 | Performance | 3 | Listes chargées à la demande, écran limité à 4 mises à jour par seconde pendant la copie. Jamais mesurée |
| 3 | Couleurs et thèmes | 3 | Thèmes clair et sombre complets. Trois couleurs fixes dans la courbe |
| 4 | Conformité Android | 4 | Composants et gestes standards |
| 5 | Adaptation à l'écran | 3 | Téléphone droit et couché, police jusqu'à 2x. Tablette et écran partagé non vus |
| | **Total** | **16/20** | **Bon** (14 à 17) |

Contrastes calculés depuis les couleurs du thème clair : orange sur son fond 6,0, vert sur blanc 5,4, texte
secondaire 8,1. Le minimum attendu est 4,5. Les fonds des blocs se distinguent très peu de la page (environ 1,05) : en
plein soleil, c'est la bordure et le signe qui portent l'information. **Ce sont des calculs, pas un essai au soleil.**

L'audit n'ajoute ni P0 ni P1. Trois points mineurs :

- **P2, accessibilité.** `ui/Components.kt`, `send/QueueHeader.kt` : chaque bloc d'alerte s'annonce tout seul.
  Plusieurs blocs peuvent parler à la suite dans TalkBack. N'annoncer que la réponse principale.
  Commande : `/impeccable harden`.
- **P2, accessibilité.** `ui/ScreenFrame.kt`, `send/QueueHeader.kt` : le bandeau et l'en-tête d'envoi arrêtent de
  grandir à 1,2x et 1,3x. C'est voulu, pour garder les échecs visibles. À juger avec une personne concernée.
  Commande : `/impeccable adapt`.
- **P3, couleurs.** `ui/SpeedChart.kt`, lignes 113 à 115 : trois couleurs fixes hors du thème.
  Commande : `/impeccable colorize`.

**Défaut qui se répète :** une couleur ou un bouton choisi sans regarder le bloc voisin. P0-1, P0-3, P1-2, P1-3, P1-4 et
P1-11 en viennent. Règle proposée : un seul verdict coloré par écran, et le bouton plein fait ce que dit ce verdict.

**Suite proposée :**

1. `/impeccable clarify` : P0-2, P0-3, P1-1, P1-5, P1-6, P1-8.
2. `/impeccable harden` : P0-1, P1-2, P1-3, P1-4, P1-7, P1-9, P1-10, P1-11.
3. `/impeccable layout` puis `/impeccable polish` : P2.
4. Relancer `/impeccable critique` et `/impeccable audit` après correction.

## 6. Ce qui est bon et ne doit pas bouger

- **Le bloc de réponse :** « Ne pas formater » ou « La carte peut être formatée », en tête et en grand.
- **La prudence du vert de ce bloc :** jamais sans deux copies, ni sans la carte branchée et relue (`carte-8-deux-copies`).
- **La carte différente :** « Dernière sauvegarde : une autre carte », sans vert (`raccord-1-autre-carte`).
- **Le contrôle avant départ :** « Attendez avant de partir », puis « À faire avant de partir » avec son bouton fixe
  (`raccord-15-depart-controle`, `raccord-11-depart-bloque`, `raccord-16-depart-connexion`).
- **Le débranchement :** cause, geste et reprise automatique, sans temps restant trompeur (`carte-5-debranchee`).
- **Les échecs d'envoi regroupés par cause,** avec une phrase qui dit quoi faire (`envoi-echecs-1-haut`).
- **Les confirmations :** le choix prudent est le bouton plein (`dur-abandon`).
- **Le bouton d'accueil qui dit ce qui manque,** et les actions toujours à la même place sous le pouce.
- **La lisibilité :** un signe et un mot avec chaque couleur, police 2x sans texte coupé, téléphone couché utilisable.

## 7. Ce qui n'a pas pu être vu

- **Aucun essai sur téléphone :** soleil, nuit, gants, une main, TalkBack, fluidité et chaleur restent à vérifier.
- **Non montrés par les images :** notifications, alerte batterie, sélecteurs Android, choix de date, confirmation de
  « Vider la file », ligne d'historique ouverte, fichiers en train d'être envoyés, voyants qui clignotent, vues SSD et
  Drive de l'onglet Fichiers.
- **Essais techniques :** vus en thème sombre et police normale seulement.
- **Écart non tranché :** `double-3-envoi` montre 0 % en tête et `double-2-historique` 23 % dans le rappel. C'est
  probablement dû aux données du test. À regarder sur un vrai envoi.

## 8. Questions pour la suite

- Un écran devrait-il pouvoir montrer du vert ailleurs que dans la réponse « peut être formatée » ?
- L'historique sert-il à décider, ou seulement à retrouver une trace ? Dans le second cas, il peut rester sans couleur.
- Un bénévole qui n'a jamais vu l'appli doit-il pouvoir finir seul une sauvegarde commencée par quelqu'un d'autre ?

`Questions skipped: delegated run`

**Choix prudents :** les archives de notes du skill n'ont pas été écrites, pour ne pas ajouter d'autres fichiers au
dépôt. Le skill signale aussi que `DESIGN.md` cite un dossier `assets/licences` qu'il ne trouve pas : non corrigé.

# Seconde passe

- **Date :** 30 décembre 2026, après la passe de design (commit `ed205de`). Même méthode, même grille, skill `impeccable`
  réellement lancé (`critique`, puis `audit` pour appli native). `Method: design review only (detector not applicable, native platform)`.
- **Preuves : 163 images refaites et regardées**, à côté des 129 de la première passe. Elles viennent des tests :
  **toujours rien de vu sur un téléphone.** `:app:testDebugUnitTest` complet : réussi. Sept images sont restées identiques
  (moins de 0,4 % d'écart calculé) et n'ont pas été rejugées. Le tableau de `docs/android-design-avant-apres.md` (devenu `docs/android-design-corrections.md`) a servi de liste, pas de preuve.
- **Rien n'a été corrigé dans l'appli.** Les paragraphes 1 à 8 ci-dessus décrivent l'ancienne version.

| | Première passe | Seconde passe | Niveau |
|---|---|---|---|
| Critique | 29/40 | **32/40** | Bon |
| Audit technique | 16/20 | **17/20** | Bon |

**Les 3 constats P0 ne sont plus là, et aucun nouveau P0 n'a été trouvé.** Il reste **4 constats P1** : un nouveau, créé par la
passe de design, et trois qui viennent de corrections incomplètes. Le plus gênant : sur « Carte analysée », le champ
« Commune ou lieu » n'est plus visible sans défiler.

## A. Contre-vérification

« Remède » : le constat est corrigé, mais la correction crée un autre problème.

| Verdict | P0 et P1 | P2 | Audit | Total |
|---|---|---|---|---|
| Corrigé | 9 | 7 | 1 | **17** |
| Corrigé en partie | 3 | 2 | 1 | **6** |
| Pas corrigé | 0 | 2 | 1 | **3** |
| Remède | 2 | 3 | 0 | **5** |

| Constat | Verdict | Ce qui le montre |
|---|---|---|
| P0-1 | Corrigé | `envoi-abime`, `envoi-abime-police-2` : un seul bloc orange, plus de vert. En police doublée, il remplit presque l'écran |
| P0-2 | Corrigé | `clair-5-historique`, `raccord-14-historique` : « Copiée sur le SSD et vérifiée », neutre. Titre de notification « Copie sur le SSD terminée. Ne pas formater. » lu dans le code, jamais vu |
| P0-3 | **Remède** | `carte-7-bilan`, `carte-autre-ssd` : la raison est juste, le vert a disparu. Mais le bouton ne suit pas le conseil (S-2) |
| P1-1 | Corrigé | `carte-1-prete`, `clair-1-bilan` : « Lecture de la carte en cours. » avec un signe d'attente |
| P1-2 | Corrigé | `dur-question-ssd` : « Choisir un autre support » est le bouton plein. « Ne pas formater » tient en une ligne |
| P1-3 | Corrigé | `raccord-10-depart-avertissement` : bloc neutre, « sans envoi pour l'instant », et « L'envoi suivra » est retiré |
| P1-4 | Corrigé | `envoi-recopier`, `envoi-ouvrir-carte` : bouton plein « Ouvrir l'onglet Carte » |
| P1-5 | **En partie** | Visible dans `envoi-bilan-1-rouvert`, avec une seule cause. Absent de l'écran dans `envoi-echecs-1-haut` et `double-police-3-file` (S-3) |
| P1-6 | Corrigé | Phrase « Les fichiers de cette liste... » lue dans `SendScreen.kt` ; aucune image ne la montre |
| P1-7 | Corrigé | `dur-deja-sauvegardee`, `raccord-21-fiches-illisibles-rien` : « Se connecter à Drive » en bouton plein |
| P1-8 | **En partie** | `dur-incomplete` nomme le bon bouton. « Relancez » reste dans `BackupJob.kt` (2 phrases), `BackupRunner.kt` (contrôle final) et `CopyService.kt` |
| P1-9 | **Remède** | `dur-ssd-plein` : raison sur le bouton. Mais le texte dit « Revenez en arrière » alors que « Changer de SSD » est dessous, et les champs sont repoussés |
| P1-10 | **En partie** | `envoi-dossier-perdu-1` à `-3` : texte plus clair, même détour, et effet de bord en R-4 (S-4) |
| P1-11 | Corrigé | `raccord-3-sans-ssd`, `raccord-4-sans-carte` : lignes neutres, « Au dernier contrôle : ». `carte-8-deux-copies` date la copie Drive |
| P2-1 | Pas corrigé | Refus fondé : noms fixés par `CAHIER-DES-CHARGES.md`, lignes 205 et 206. La gêne reste |
| P2-2 | Corrigé | `carte-8-deux-copies` : « Analyser de nouveau » en contour. Pas de bouton plein, et c'est juste : tout est fini |
| P2-3 | Corrigé | `carte-1-prete`, `etat-supports-ouverts` : chevron et « Appuyez pour vous connecter. » |
| P2-4 | En partie | « sans nom (5678-EF00) » dans `raccord-1-autre-carte`. `dur-question-ssd` dit encore « 9999-0000 » tout seul |
| P2-5 | **Remède** | `carte-2-analysee` : phrase utile, mais elle repousse les champs (R-1) |
| P2-6 | **Remède** | `carte-2-analysee` : consigne lisible, mais plus haute de deux lignes (R-1) |
| P2-7 | Corrigé | `envoi-cours-3-ssd` : « SSD débranché » |
| P2-8 | Corrigé | `envoi-dix-mille` : bouton commun en tête, plus de gros bouton par fichier |
| P2-9 | Corrigé | `envoi-abime`, `envoi-pause-1-demandee` : guillemet et bord gauche |
| P2-10 | Pas corrigé | Refus fondé : couleurs fixées par le cahier des charges, ligne 209. La croix rouge normale reste (`fichiers-2-voyants`) |
| P2-11 | Corrigé | `fichiers-2-voyants` : les fichiers commencent tout en haut |
| P2-12 | **Remède** | `essais` : bon ordre et phrases claires, mais le bouton est coupé (R-2) |
| P2-13 | Corrigé | `reglages-notifications-coupees`, `etat-batterie-faible` : notifications **et batterie**. La table du designer dit encore « Batterie non faite » |
| P2-14 | En partie | Marge correcte en police normale, encore juste en police doublée |
| Audit, annonces | En partie | Seuls réponses, lectures et échecs s'annoncent. Deux réponses à la suite parlent encore (`raccord-21-fiches-illisibles-rien`). TalkBack jamais écouté |
| Audit, police plafonnée | Pas corrigé | Refus acceptable : le bandeau se couperait |
| Audit, couleurs de courbe | Corrigé | `SpeedChart.kt` n'a plus de couleur fixe, tout est dans `Theme.kt` |

**Points N du designer :**

| Point | Verdict | Preuve et réserve |
|---|---|---|
| N1 Bilan d'échec caché | Corrigé | `envoi-bilan-2-fin`, `etat-envoi-fini-echec` : bilan en tête. Pas après réouverture (S-3) |
| N2 Saisies perdues | Corrigé | Code et test seulement, rien à voir sur une image |
| N3 Son promis à tort | Corrigé | `copie-notifications-coupees` : clair, bouton au bon endroit |
| N4 Premier lancement | Corrigé | `premier-1`, `-2` et `-4`. `premier-3-fichiers` est pris pendant « Lecture en cours... » : état final non vu |
| N5 Jargon de Drive | En partie | `etat-fichiers-drive` : bon geste d'abord, mais « réglage Google Cloud de l'appli » reste |
| N6 Calendrier couché | Corrigé | `calendrier-paysage` tient. Textes anglais et date « 10/18/2026 » : langue du test, à regarder sur le téléphone |
| N7 Jours dans l'historique | Corrigé | `historique`, `etat-historique-ouvert` |

**Les quatre refus sont justifiés.** P2-1 et P2-10 sont dans le cahier des charges : c'est à Julien de décider. P1-2 est mieux
résolu que ma proposition. P1-10 touche la logique de la file et doit être décidé à part, mais reste un P1.

## B. Régressions

**Les deux signalées sont confirmées.** Mesures en points d'une image de 400 de large.

| # | Images | Avant | Après | Gravité |
|---|---|---|---|---|
| R-1 | `carte-2-analysee`, `raccord-13-annee` | « Animal » et « Commune ou lieu » visibles | « Commune ou lieu » sorti, « Animal » collé au bord. Tout est descendu d'environ 94 points | **P1** (S-1) |
| R-1 | `raccord-7-analyse` | Les deux champs commencent à l'écran | « Animal » coupé, « Commune ou lieu » sorti | **P1** (S-1) |
| R-1 | `raccord-20-fiches-illisibles`, `grands-caracteres` | « Nouvelle intervention » visible | Le choix sélectionné est sorti de l'écran | **P1** (S-1) |
| R-1 | `dur-ssd-plein`, `carte-file-fermee`, `clair-3-analysee` | - | Même effet : champs sortis ou coupés | **P1** (S-1) |
| R-2 | `essais`, `etat-essais-clair` | « Copier et vérifier » entier | Bouton coupé, et la raison de son extinction est cachée dessous | P2 (T-1) |
| R-3 | `raccord-1-police-2`, `raccord-1-clair-grand`, `double-police-1-bilan` | Dernière sauvegarde visible | La ligne pliée des supports la repousse en grande police | P2 (T-2) |
| R-4 | `envoi-dossier-perdu-3` | « Vider la file » visible | Coupé par la barre, alors que le texte dit d'appuyer dessus | P1, avec S-4 |
| R-5 | `envoi-recopier`, `envoi-ligne-illisible` | Une alerte rouge, une orange | Une rouge et deux triangles orange dans le même bloc | P2 (T-3) |

**« Carte et SSD branchés » plié : bon choix.** L'état se comprend d'un coup d'oeil : titre complet, place libre, et triangle orange
avec « SSD pas branché » ou « Carte pas branchée » (`raccord-3-sans-ssd`, `raccord-4-sans-carte`). Il se déplie seul si un support
reste à choisir. Deux limites : « Changer » est caché quand on en a besoin (S-2), et la grande police (R-3).

**Vérifié, pas de régression :** l'absence de bouton plein sur une copie en cours, un envoi en cours ou une carte finie est
voulue et juste. L'ordre « consigne, puis nom du dossier » de `carte-4-en-cours` est meilleur qu'avant.

## C. Nouvelles notes

| # | Critère | Avant | Après | Pourquoi |
|---|---|---|---|---|
| 1 | État visible | 3 | **4** | Lecture signalée, « SSD débranché » dit, supports résumés, notifications coupées annoncées |
| 2 | Langage de l'utilisateur | 3 | 3 | « Source originelle » reste par choix, « Google Cloud » aussi. Le reste a bien progressé |
| 3 | Contrôle et retour | 3 | 3 | Les saisies sont gardées, mais un dossier Drive perdu oblige toujours à vider la file |
| 4 | Cohérence | 2 | **3** | Plus de vert contre rouge. Pas 4 : texte et bouton se contredisent encore (`carte-autre-ssd`, `dur-ssd-plein`) |
| 5 | Prévention des erreurs | 3 | 3 | Le bouton prudent est devant, mais les champs qui nomment le dossier sont cachés : plus de dossiers « à renommer » |
| 6 | Reconnaître plutôt que se souvenir | 3 | 3 | « Ne pas formater » revient dans Envoi, mais sous les échecs |
| 7 | Rapidité d'usage | 3 | 3 | Relance groupée en haut : gagné. Défilement obligatoire à chaque nouvelle intervention : perdu |
| 8 | Sobriété | 3 | 3 | Accueil plus court, mais plusieurs corrections ont ajouté du texte |
| 9 | Sortir d'une erreur | 3 | 3 | Les bons boutons sont là dans trois cas. Restent le mauvais SSD et le dossier perdu |
| 10 | Aide | 3 | **4** | Premier lancement, onglets vides et essais expliqués en peu de mots |
| | **Total** | **29** | **32/40** | **Bon** (28 à 35) |

| # | Audit | Avant | Après | Pourquoi |
|---|---|---|---|---|
| 1 | Accessibilité | 3 | 3 | Icônes à la taille du texte et moins d'annonces, mais TalkBack jamais écouté |
| 2 | Performance | 3 | 3 | Rien de nouveau mesuré |
| 3 | Couleurs et thèmes | 3 | **4** | Plus de couleur fixe hors du thème, clair et sombre complets |
| 4 | Conformité Android | 4 | 4 | Toujours une vraie appli Android |
| 5 | Adaptation à l'écran | 3 | 3 | Téléphone couché et grande largeur meilleurs. En grande police, l'essentiel descend encore |
| | **Total** | **16** | **17/20** | **Bon** (14 à 17) |

**Ce qui ferait passer à 35 :** S-1 (critères 5 et 7) et S-2 avec T-4 (critère 4). Pas besoin de refonte.

## D. Constats P1 restants

Chemins : `android/app/src/main/kotlin/fr/julok/esamsauvegarde/`, sauf mention contraire.

### S-1. Les champs qui nomment le dossier sont sous le bord

- **Images :** `carte-2-analysee`, `raccord-7-analyse`, `raccord-13-annee`, `grands-caracteres`.
- **Problème :** avec un dossier du même jour, on voit une date et « Sauvegarder et envoyer », pas où écrire le lieu.
  Fatigué, on appuie, et le dossier s'appelle « à renommer ». L'alerte orange du bas prévient, sans montrer le champ.
- **Correction, trois raccourcis :**
  1. une seule ligne : « Lu sur la carte : 3 fichiers (2 vidéos, 1 autre), 120 Ko. » ;
  2. « Comparez avec l'appareil. S'il en montre plus, rebranchez la carte. » ;
  3. « Même intervention ? Choisissez son dossier. »
- **Gain estimé :** environ 80 points ; il en faut 75 pour retrouver les deux champs dans `carte-2-analysee`. `raccord-7-analyse` a une
  ligne de plus et demandera davantage. À contrôler sur l'image, avec un essai qui vérifie que « Commune ou lieu » est visible sans défiler.
- **Fichier :** `backup/PreparedScreen.kt`.

### S-2. Mauvais SSD : le texte dit de le changer, le bouton dit d'analyser

- **Images :** `carte-autre-ssd`, `carte-7-bilan`.
- **Vu :** « Branchez celui de la dernière sauvegarde. » Bouton plein : « Analyser la carte ». « Changer » est caché dans la
  ligne pliée « Carte et SSD branchés », qui paraît tout approuver.
- **Problème :** suivre le bouton mène à recopier toute la carte sur un autre SSD. Aucun fichier n'est perdu, mais le temps
  et la place le sont, et les copies se dispersent.
- **Correction :** bouton plein « Changer de SSD », puis « Analyser quand même » en contour. Ligne pliée : « Carte branchée,
  autre SSD », avec le triangle orange.
- **Fichiers :** `backup/BackupScreen.kt` (`HomeActions`), `copy/SupportLines.kt` (`Supports`).

### S-3. Après réouverture, « Ne pas formater » est sous les échecs

- **Images :** `envoi-echecs-1-haut`, `double-police-3-file`. À comparer avec `envoi-bilan-2-fin`, correct.
- **Problème :** le bilan ne passe en tête que si l'appli n'a pas été fermée. Avec plusieurs causes, ou en grande police, la
  consigne est hors de l'écran, alors que c'est la réponse attendue.
- **Cause :** `summed` exige `run?.outcome == RunOutcome.PARTIAL`. Rouverte, l'appli n'a plus ce résultat.
- **Correction :** même place dans les deux cas : le bilan en tête dès que l'envoi est arrêté avec un échec à traiter. Textes inchangés.
- **Fichier :** `send/SendScreen.kt` (`QueueList`).

### S-4. Dossier Drive perdu : toujours quatre étapes, et la sortie est coupée

- **Images :** `envoi-dossier-perdu-1` à `-3`.
- **Problème :** la phrase ajoutée rassure, mais fait passer « Vider la file » sous la barre dans le troisième cas.
- **Correction immédiate :** « Pour un autre dossier : « Vider la file » plus bas, puis choisissez de nouveau. Aucun fichier n'est
  effacé. » Mettre « Vider la file » juste sous le bloc, avant l'interrupteur des données mobiles.
- **Correction de fond :** le bouton « Choisir un autre dossier » décrit par le designer. **À décider par Julien.**
- **Fichiers :** `send/SendScreen.kt`, `android/core/.../core/queue/Destination.kt` (`ELSEWHERE`).

## E. Constats P2 restants

| # | Image | Problème | Correction | Fichier |
|---|---|---|---|---|
| T-1 | `essais` | « Copier et vérifier » coupé, raison invisible | Remplacer l'introduction par « Mesure de vitesse, avec un seul fichier. » et l'essai B par « Copie de la carte vers le SSD. » | `copy/CopyScreen.kt` |
| T-2 | `raccord-1-police-2`, `double-police-1-bilan` | En grande police, la ligne des supports passe avant la dernière sauvegarde | À partir de 1,5x, la placer après | `backup/BackupScreen.kt` |
| T-3 | `envoi-recopier` | Trois alertes proches pour un seul problème | Un seul triangle par bloc : titre en couleur du texte, triangle sur « Ne pas formater » | `send/SendScreen.kt` (`Finished`) |
| T-4 | `dur-ssd-plein` | Le texte dit « Revenez en arrière », le bouton le fait déjà. Aucun bouton plein | « Le SSD n'a plus assez de place : 120 Go libres. » et « Changer de SSD » en bouton plein | `backup/PreparedScreen.kt` |
| T-5 | code seulement | « Relancez » sans bouton de ce nom | « Appuyez sur « Analyser la carte ». » | `backup/BackupJob.kt`, `android/core/.../core/backup/BackupRunner.kt` |
| T-6 | `dur-question-ssd` | « 9999-0000 » sans explication | « L'appli va écrire sur un support sans nom (9999-0000). » | `android/core/.../core/copy/VolumeRules.kt` |
| T-7 | `etat-fichiers-drive` | « Réglage Google Cloud de l'appli » ne dit rien à un bénévole | « Google n'a pas répondu. Vérifiez le réseau, puis réessayez. Si cela continue, prévenez le responsable de l'appli (code : ...). » | `drive/GoogleAuth.kt` |
| T-8 | `carte-8-deux-copies`, `etat-large-carte` | « Drive pas connecté » juste sous « Deux copies vérifiées, SSD et Drive » : fait douter | Sous une réponse verte, ne garder que la place libre | `copy/SupportLines.kt` |
| T-9 | `dur-dossier-vide` | Dossier vide, et bouton « Cochez ce qu'il faut envoyer » | Bouton « Revenir au dossier précédent » | `send/ChooseScreens.kt` |
| T-10 | barre du bas, police doublée | « Historique » encore près du bord | À juger sur le téléphone avant de changer | `ui/EsamRoot.kt` |

P2-1 et P2-10 ne sont pas repris : ils demandent d'abord une décision sur le cahier des charges.

## F. Écrans ajoutés depuis la première passe

- **Premier lancement (`premier-*`) : bon.** Une consigne, un bouton, « rien n'y est écrit ni effacé » au bon moment. Tient en police
  doublée et téléphone couché. L'ordre des gestes est clair.
- **États vides et `envoi-retire` : bons.** Le message « Le fichier reste sur le SSD » répond à la bonne inquiétude.
- **`copie-notifications-coupees` : très bon.** Dit la conséquence, puis donne le bouton.
- **`carte-autre-ssd` :** texte bon, bouton mauvais (S-2).
- **`carte-file-fermee` :** l'explication est claire, mais date et champs sont sortis de l'écran (S-1).
- **Batterie (`etat-batterie-*`) : bon.** Dit le risque et le geste. Rien à changer.
- **Fichiers du SSD :** clair. **Fichiers de Drive :** seul le cas d'échec est montré (T-7). La liste réelle n'a pas été vue.
- **Historique ouvert : bon.** « Ne pas formater » y est. Fermée, la ligne ne le dit pas : acceptable, l'historique ne sert pas à décider.
- **Envoi en cours : bon.** Fichiers, vérification et reste se distinguent, aussi en clair et en police doublée.
- **`etat-envoi-fini-echec` :** bon ordre. « 8 fichiers sauvegardés, 8 échecs » se lit mal, mais c'est une phrase écrite par le test :
  l'appli ajoute « 0 envoyé et vérifié ».
- **Calendrier :** tient dans les deux sens. Français à confirmer sur le téléphone.
- **Grande largeur (`etat-large-*`) : correct.** Texte limité en largeur, bouton en bas. Aucun écran réglé pour tablette, et ce n'est pas
  un besoin connu.

## G. Ce qui n'a toujours pas été vu

Aucun essai sur téléphone : soleil, gants, une main, TalkBack, chaleur, notifications réelles. Les notifications, les sélecteurs
Android et la liste réelle de Drive ne sont sur aucune image. Ces deux notes valent pour des images de test et du code.

**Ordre proposé :** S-1, S-3, S-2, puis T-1 et T-4. Décider ensuite de S-4 avec Julien.

# Troisième passe

- **Date :** 30 décembre 2026, sur le commit `aa4193d`. Même rôle indépendant, même grille, skill `impeccable` réellement lancé
  (`critique`, puis `audit` pour appli native). `Method: design review only (detector not applicable, native platform)`.
- **Preuves :** 163 images refaites, tests de l'appli et du moteur réussis. 57 images ont changé : toutes regardées, avant et après côte
  à côte. Les 106 autres sont identiques à moins de 0,4 % près (écart calculé) : une vingtaine revues, pas les autres.
- **Toujours rien de vu sur un téléphone. Rien n'a été corrigé dans l'appli.**

| | Première | Seconde | Troisième | Niveau |
|---|---|---|---|---|
| Critique | 29/40 | 32/40 | **34/40** | Bon |
| Audit technique | 16/20 | 17/20 | **17/20** | Bon |

**Aucun P0. Il reste 2 P1 :** le bouton « Changer de SSD » quand le SSD est plein (U-1, court à corriger) et le dossier Drive
perdu (S-4, à décider par Julien).

## Contre-vérification

| Constat | Verdict | Ce qui le montre |
|---|---|---|
| S-1 | **En partie** | Les deux champs sont entiers dans `carte-2-analysee`, `raccord-13-annee`, `raccord-7-analyse`, `raccord-6-remplace-interrompue`, `clair-3-analysee` et `dur-ssd-plein`. Toujours sous le bord dans `carte-file-fermee`, `raccord-20-fiches-illisibles` **et `grands-caracteres`**. Reste en P2 (U-2) |
| S-2 | Corrigé | `carte-autre-ssd` : « Changer de SSD » plein, « Analyser quand même » en contour, « Carte branchée, autre SSD » avec le triangle. Dans le code, le bouton ouvre bien le choix du SSD |
| S-3 | Corrigé | `envoi-echecs-1-haut`, `double-police-3-file`, `envoi-echecs-paysage` : « Ne pas formater la carte » en premier, partout. Un coût en police doublée (U-3) |
| S-4 | **Pas corrigé** | Le texte est plus court et « Vider la file » est visible. Le détour reste entier : proposition écrite, rien de codé |
| T-1 | Corrigé | `essais`, `etat-essais-clair` : « Copier et vérifier » entier, avec « Il manque la vidéo : voir le point 3. » |
| T-2 | Corrigé | `raccord-1-police-2`, `raccord-1-clair-grand`, `double-police-1-bilan` : la dernière sauvegarde remonte |
| T-3 | **En partie** | Corrigé dans `envoi-recopier` et `envoi-ligne-illisible`. Deux triangles orange et un signe rouge restent dans `envoi-bilan-2-fin` et `etat-envoi-fini-echec` (U-4) |
| T-4 | **Remède** | `dur-ssd-plein` : texte et bouton d'accord, mais le bouton n'ouvre pas le choix du SSD (U-1) |
| T-5 | Corrigé | Lu dans `BackupJob.kt` et `BackupRunner.kt`, pas sur une image. « Relancez » reste dans l'onglet Envoi, où le bouton « Relancer » existe |
| T-6 | Corrigé | `dur-question-ssd` : « un support sans nom (9999-0000) » |
| T-7 | En partie | `etat-fichiers-drive` est clair. L'autre message, « Google ne reconnaît pas cette appli », montre encore « SHA-1 ». Acceptable : le bon geste vient d'abord |
| T-8 | Corrigé | `carte-8-deux-copies`, `etat-large-carte` : « 34,4 Go libres » seulement |
| T-9 | Corrigé | `dur-dossier-vide` : « Revenir en arrière » |
| T-10 | Inchangé | Conforme au conseil : à juger sur le téléphone |

**Les cinq « remèdes » de la seconde passe :**

| Constat | Verdict | Pourquoi |
|---|---|---|
| P0-3 | Corrigé | Le bouton suit maintenant le conseil (S-2) |
| P1-9 | **Remède** | Champs revenus, texte juste, mais bouton trompeur (U-1) |
| P2-5, P2-6 | Corrigés | Lus d'un trait, champs revenus dans le cas courant |
| P2-12 | Corrigé | Bouton entier et raison visible (T-1) |

**Régressions de la seconde passe :** R-2, R-3 et R-4 ont disparu. R-1 et R-5 restent dans les cas de S-1 et de T-3.

## Régressions de ce tour

- **SSD plein sans bouton éteint :** la raison est claire. « Pas assez de place sur le SSD », en rouge juste au-dessus du bouton, se lit
  mieux que l'ancien bouton gris. Le problème est ce que fait le bouton (U-1).
- **Police doublée, envoi en échec :** la consigne repousse le geste à faire sous le bord (U-3).
- **`envoi-recopier`, `envoi-ouvrir-carte` :** « Vider la file » est coupé, sans conséquence : aucune phrase n'y renvoie.
- **Vérifié, rien à signaler :** le « 61 % » n'est pas rogné, aucun verdict de la carte n'est descendu, et sur les images
  regardées aucun autre bouton plein ne contredit sa phrase.

## P1 restants

### U-1. SSD plein : « Changer de SSD » ne propose pas de SSD

- **Image :** `dur-ssd-plein`. La suite est **lue dans le code, aucune image ne la montre**.
- **Problème :** le bouton ferme seulement l'analyse (`BackupModel.leave()`). On revient à l'accueil, où le bouton plein est
  « Analyser la carte », sur le même SSD plein. Si une sauvegarde a déjà été faite, « Changer » est en plus caché dans la ligne pliée
  « Carte et SSD branchés ». On peut donc tourner en rond. Dans `carte-autre-ssd`, le même bouton ouvre bien le choix du SSD.
- **Pas un P0 :** rien n'est perdu ni écrit. Mais c'est le seul geste proposé, à un moment où la carte n'a pas encore été copiée.
- **Correction :** garder le texte « Changer de SSD » et ouvrir tout de suite le choix du SSD. Une fois le SSD choisi, revenir à
  l'accueil, où s'affichent la question ou le refus éventuels, puis « Analyser la carte ». Si l'on annule le choix, rester sur cet écran.
  Ajouter un essai qui appuie sur le bouton : l'actuel vérifie seulement qu'il est actif.
- **Si ce n'est pas fait :** nommer ce qui se passe vraiment, « Revenir à l'accueil », et écrire « Le SSD n'a plus assez de place :
  120 Go libres. À l'accueil, ouvrez « Carte et SSD branchés », puis « Changer ». »
- **Fichiers :** `backup/PreparedScreen.kt`, `copy/SupportLines.kt` (`rememberSsdPicker`).

### S-4. Dossier Drive perdu : vider la file et tout choisir de nouveau

- **Images :** `envoi-dossier-perdu-1` à `-3`.
- **Correction :** un bouton « Choisir un autre dossier » qui garde la liste. La phrase devient : « Le dossier d'arrivée est introuvable
  dans Drive. Rétablissez-le, ou choisissez un autre dossier. »
- **À décider par Julien, pas dans l'urgence :** cela touche la logique de la file, surtout pour un fichier déjà commencé. Le texte
  actuel suffit pour s'en sortir sans perte.
- **Fichiers :** `send/SendScreen.kt`, `android/core/.../core/queue/Destination.kt` et `UploadQueue`.

## P2 restants

Les gains de place sont estimés, à contrôler sur l'image.

| # | Image | Problème | Correction | Fichier |
|---|---|---|---|---|
| U-2 | `carte-file-fermee`, `raccord-20-fiches-illisibles`, `grands-caracteres` | Champs du dossier sous le bord. Cas rares ou grande police, et l'alerte du bas prévient | Raccourcir les alertes : « La file d'envoi ne s'ouvre pas : rien ne part vers Drive. Gardez les cartes. » et « Fiches des cartes illisibles sur ce SSD. Vos fichiers copiés sont toujours là. » Cela ne suffira pas seul | `backup/PreparedScreen.kt` et l'endroit où ces textes sont écrits |
| U-3 | `envoi-echecs-police-2` | « Refaites la sauvegarde de cette carte » passe sous le bord | Cause plus courte : « Contenu différent sur le SSD. Rien n'est envoyé. » | `send/SendStatus.kt` |
| U-4 | `envoi-bilan-2-fin`, `etat-envoi-fini-echec` | Trois alertes pour un problème, alors que l'écran rouvert n'en a plus que deux | Même présentation dans les deux cas : consigne en tête, titre sans triangle | `send/SendScreen.kt` (`Finished`) |
| U-5 | `carte-2-analysee` | « Sans animal ni lieu : « à renommer ». » est devenu trop court : on ne sait plus que c'est le nom du dossier | « Sans nom, dossier « à renommer ». » | `backup/PreparedScreen.kt` |

T-7 et T-10 restent comme dit plus haut. P2-1 et P2-10 attendent toujours une décision sur le cahier des charges.

## Notes

| # | Critère | Seconde | Troisième | Pourquoi |
|---|---|---|---|---|
| 1 | État visible | 4 | 4 | « Autre SSD » est maintenant dit aussi |
| 2 | Langage de l'utilisateur | 3 | 3 | Plus simple, mais « Source originelle » reste par choix |
| 3 | Contrôle et retour | 3 | 3 | S-4 inchangé |
| 4 | Cohérence | 3 | 3 | Le même bouton « Changer de SSD » fait deux choses différentes (U-1) |
| 5 | Prévention des erreurs | 3 | **4** | Champs du dossier visibles dans le cas courant, bouton prudent devant sur un autre SSD |
| 6 | Reconnaître plutôt que se souvenir | 3 | **4** | « Ne pas formater » en tête de l'envoi, même après réouverture |
| 7 | Rapidité d'usage | 3 | 3 | Défilement en moins, mais l'appareil reste sous le bord quand un dossier du même jour existe |
| 8 | Sobriété | 3 | 3 | Textes raccourcis ; l'envoi fini garde trois alertes (U-4) |
| 9 | Sortir d'une erreur | 3 | 3 | Mauvais SSD réglé ; SSD plein et dossier perdu non |
| 10 | Aide | 4 | 4 | Inchangé |
| | **Total** | **32** | **34/40** | **Bon** (28 à 35) |

**Audit, 17/20, inchangé :** accessibilité 3, performance 3, couleurs 4, conformité Android 4, adaptation 3. La grande police progresse
sur l'accueil (T-2), mais U-2 et U-3 empêchent de monter. L'accessibilité et la performance ne monteront qu'avec un vrai téléphone.

**J'avais annoncé 35** avec S-1, S-2 et T-4. Le point manquant vient de T-4 : U-1 corrigé, la cohérence passerait à 4.

**Conseil :** corriger U-1, puis s'arrêter là pour les images. La suite utile est l'essai sur le téléphone : soleil, gants, TalkBack,
notifications et vrai Drive.
