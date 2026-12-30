# Appli Android : la fiche d'essais à suivre sur le S24 Ultra

Point d'entrée unique, pour la version `0.9.1-lot5`. Elle rassemble ce qui n'a pas pu être prouvé sans
matériel.

**Rien de cette version n'a été essayé sur un vrai téléphone, une vraie carte, un vrai SSD ni le vrai Drive.**
Tout ce que l'appli annonce a seulement été testé sur ordinateur, avec de faux supports et un faux Drive.

| Si vous avez | Faites | Ensuite |
|---|---|---|
| 45 minutes | La partie 1, l'essai de confiance | Vous pouvez vous servir de l'appli, en comptant encore les fichiers à la main |
| Une demi-journée de plus | La partie 2, les pannes | Vous savez ce qu'elle fait quand ça se passe mal |
| 30 minutes, après la partie 1 | Le [rangement dans Drive (lot 5)](android-lot-5-essais.md) : R3 à R7c, puis R9 | Vous pouvez ranger, et mettre à la corbeille sans fausser le bilan |
| Du temps plus tard | La partie 3, les cas rares | Confort, vitesse, cas limites |

**Tant que l'essai de confiance n'est pas réussi : ne formatez aucune carte sur la foi de l'appli**, même si
elle affiche deux copies vérifiées.

Les libellés de boutons entre guillemets sont ceux de l'appli à la date de cette fiche. S'ils diffèrent un peu,
c'est le sens qui compte, et notez-le.

Après un essai raté : onglet **Historique**, toucher la ligne, **Partager le journal**.

## 0. Avant d'installer (5 minutes)

1. Ouvrez la version actuelle, onglet **Envoi**. Laissez la file finir, ou **Vider la file**.
   Les fichiers mis en file par l'ancienne version ne profitent pas du nouveau contrôle contre la carte.
2. Installez la nouvelle version **par-dessus** l'ancienne, sans désinstaller (même clé de signature).
   Désinstaller effacerait la connexion à Drive et la mémoire de l'appli.
3. Roue dentée en haut : en bas des réglages, la version affichée est `0.9.1-lot5`, et Drive est toujours
   connecté avec le bon dossier d'année.

- [ ] Fait. Version lue : ______

Après l'installation, vérifiez aussi que le SSD est toujours reconnu et que la ligne « Cartes connues » est
toujours là (une carte d'avant la mise à jour peut y être à ne pas formater : c'est attendu).

Si l'installation est refusée, ne désinstallez pas tout de suite : notez le message.

**À prévoir après la mise à jour** : chaque carte déjà connue de l'appli est relue **une fois en entier** à sa
prochaine sauvegarde. Rien n'est recopié, mais elle affiche « Ne pas formater » (avec des fichiers « pas
sauvegardés ») tant que ce n'est pas fait. L'écran d'analyse dit « à copier ou à contrôler ». Il en va de même
pour des fichiers déjà copiés depuis une autre carte. Ensuite, plus rien n'est relu. La durée n'a jamais été
mesurée sur un téléphone : prévoyez du temps, à la maison, pas sur le terrain.

## 1. Essai de confiance (30 à 45 minutes)

**Matériel** : S24 Ultra chargé, hub avec son alimentation, SSD de sauvegarde, lecteur et une carte **dont les
fichiers existent déjà ailleurs**, avec l'appareil qui l'a filmée (ou une caméra pour ajouter un clip), 5 à
10 Go dont au moins une vidéo de plus de 1 Go (plus de 4 Go si vous en avez), le Wi-Fi de la maison, et un
ordinateur pour la vérification finale.

**Ce qu'il prouve** : le chemin réel d'une fin d'intervention, de la carte à Drive, et que le vert n'apparaît
pas à tort sur une carte qui a resservi.

**À ne pas faire tant qu'il n'est pas passé** : formater, partir en intervention sans votre méthode habituelle
de secours.

### C1. Installer et brancher

1. Sur la carte, ajoutez au moins un fichier jamais sauvegardé avec l'appli (filmez quelques secondes).
2. Branchez le hub, son alimentation, le SSD, puis le lecteur avec la carte.
3. Ouvrez l'appli, onglet **Carte**.

**Réussi si** : la carte et le SSD sont reconnus en quelques secondes, et l'appli dit en grand « Ne pas formater »
(aucun fichier de cette carte sur ce SSD, ou des fichiers pas encore sauvegardés).

- [ ] Réussi. Notes : ______

### C2. Analyser et lancer

1. Touchez **Analyser la carte** (au besoin **Choisir la carte** puis **Choisir le SSD** d'abord).
2. **Comparez le nombre de fichiers et le volume lus avec ce que montre l'appareil.** Notez-les : ______
3. Intervention d'essai (animal « Essai », commune au choix), nom de l'appareil.
4. **Envoyer aussi vers Drive** activé. **Sauvegarder et envoyer**. Verrouillez le téléphone.
   Tant que l'écran dit « Attendez avant de partir », attendez avant de verrouiller.

**Réussi si** : la copie démarre sans attendre la réponse de Google, puis l'écran dit « Vous pouvez partir »
(avec le dossier de l'année), ou « À faire avant de partir » avec le geste à faire et son bouton en bas.

- [ ] Réussi. Notes : ______

### C3. Attendre le verdict, sans toucher

1. Attendez le son de fin de copie, puis celui de fin d'envoi.
2. Déverrouillez, regardez les notifications et l'écran.

**Réussi si** :
- fin de copie : « Sauvegarde terminée. N copiés et vérifiés, M déjà sauvegardés, 0 échec. » ; la notification
  dit « Copie sur le SSD terminée. Ne pas formater. » tant que Drive n'a pas tout confirmé ;
- fin d'envoi : « N fichiers sauvegardés et vérifiés, N envoyés et vérifiés, 0 échec. » ;
- les nombres correspondent à celui noté en C2 ;
- aucun geste n'a été demandé en route.

- [ ] Réussi. Durée de la copie : ______ Durée totale : ______

### C4. Retrouver le bilan de la carte

1. Carte et SSD branchés, onglet **Carte**.
2. Lisez le bilan de la carte branchée.

**Réussi si** : en grand « La carte peut être formatée dans l'appareil », puis « Deux copies vérifiées, SSD et Drive. La copie dans Drive a été
vérifiée au moment de l'envoi. » Les supports tiennent en une ligne, « Carte et SSD branchés ».
**Ne la formatez pas encore**, continuez.

- [ ] Réussi.

### C5. Le vert doit disparaître

1. Retirez la carte, filmez quelques secondes avec l'appareil, remettez-la dans le lecteur.
2. Regardez l'onglet **Carte**.

**Réussi si** : le vert disparaît en quelques secondes et l'appli dit « Ne pas formater », avec le nombre de
fichiers nouveaux. **Aucun vert, même un instant, avant qu'elle ait relu la carte.**

3. **Analyser la carte**, même intervention, **Sauvegarder et envoyer**.

**Réussi si** : seul le nouveau fichier est copié et envoyé, puis le bilan redevient « La carte peut être formatée dans l'appareil ».

- [ ] Réussi. Notes : ______

### C6. Vérifier sans croire l'appli

1. Dans l'appli **Google Drive** : ouvrez le dossier de l'intervention d'essai. Comptez les fichiers, lisez la
   grosse vidéo jusqu'à la fin.
2. Débranchez proprement, branchez le SSD à l'ordinateur : dans
   `ESAM/01 - Secours/<année>/<intervention>/<appareil>/`, comptez les fichiers et ouvrez la grosse vidéo.
3. Si possible, comparez l'empreinte SHA-256 de la grosse vidéo sur la carte et sur le SSD (identiques).

**Réussi si** : même nombre partout, vidéos entières, lisibles jusqu'au bout, en un seul fichier.

- [ ] Réussi. Nombre : carte ______ SSD ______ Drive ______

**Essai de confiance réussi** (C1 à C6 tous cochés) : [ ] oui, le ______

Après cette réussite, pour les premières interventions réelles, comptez encore les fichiers dans Drive avant de
formater, tant que la partie 2 n'est pas passée.

## 2. Les pannes

Utilisez toujours une carte dont les fichiers existent ailleurs, et un SSD sans données uniques pour les
essais de débranchement. Les fiches des lots précédents couvrent aussi ces points, avec d'autres variantes :
[lots 2 à 4](android-lots-2-3-4-essais.md) (S4 à S10, E4 à E9, T1 à T5, P1 à P8).

### Débranchements et arrêts

| N° | Gestes | Réussi si | Ce qu'il prouve, et quoi éviter avant | Fait et notes |
|---|---|---|---|---|
| P1 Carte retirée | Pendant la copie, retirer la carte, attendre le son, la remettre | « Carte débranchée. Rebranchez-la : la sauvegarde reprendra toute seule. » puis reprise seule, fichiers finis non recopiés, aucun doublon | La reprise. Avant : ne pas toucher la carte pendant une copie | [ ] |
| P2 SSD retiré | Même chose avec le SSD | « SSD débranché. Rebranchez-le... » puis reprise ; aucun fichier vide ou tronqué sous son vrai nom ; aucun `.esam-partiel` à la fin | Le SSD abîmé par un arrachement n'est pas couvert. Avant : pas de SSD avec des données uniques | [ ] |
| P3 SSD retiré après la fin | Arracher le SSD juste après « Sauvegarde terminée », l'ouvrir sur un ordinateur, puis relancer la même carte | Tous les fichiers s'ouvrent, et l'appli dit « Rien de nouveau » | Que les noms et l'index sont vraiment écrits sur le SSD. Avant : éjecter proprement | [ ] |
| P4 Appli tuée pendant la copie | Réglages Android, **Forcer l'arrêt**, puis rouvrir | **Reprendre la sauvegarde** suffit, aucun `.esam-partiel` à la fin | Elle ne repart pas seule. Avant : ne pas fermer l'appli pendant une copie | [ ] |
| P5 Appli tuée pendant l'envoi | La fermer par le gestionnaire de tâches, rouvrir | Dès l'onglet **Carte**, un rappel « Envoi arrêté » ; dans l'onglet **Envoi**, un appui sur **Reprendre l'envoi** repart au pourcentage atteint | Android ne relance pas seul après cet arrêt. Avant : laisser l'appli ouverte en arrière-plan | [ ] |
| P6 Redémarrage | Pendant l'envoi, redémarrer, déverrouiller, ne rien toucher | File intacte, l'envoi repart, un seul exemplaire de chaque fichier dans Drive | La file survit. Avant : ne pas compter sur un redémarrage en route | [ ] |
| P7 SSD retiré pendant l'envoi, moins de 30 min | Retirer en plein fichier, remettre | Reprise seule, tout vérifié | La reprise courte. Avant : ne pas débrancher le SSD pendant un envoi | [ ] |
| P8 SSD retiré plus de 30 min | Retirer 35 minutes, remettre, ouvrir l'onglet **Envoi** | Une seule sonnerie ; l'envoi repart dès l'ouverture de l'onglet | Sans ouvrir l'appli, il réessaie seul, de plus en plus rarement | [ ] |

### Réseau et Google

| N° | Gestes | Réussi si | Ce qu'il prouve, et quoi éviter avant | Fait et notes |
|---|---|---|---|---|
| P9 Mode avion | 5 minutes pendant une grosse vidéo (plus de 5 Go si possible) | Reprise sans geste, sans repartir de 0 %. Noter le délai : ______ | La reprise. Avant : surveiller les envois en route | [ ] |
| P10 Réseau haché | Trajet avec au moins 5 coupures | Aucun fichier en échec. Noter la plus longue attente après le retour : ______ | L'attente d'Android double à chaque fois, elle peut devenir longue | [ ] |
| P11 Départ sans réseau | **Sauvegarder et envoyer** en mode avion, puis rendre le Wi-Fi | La copie démarre aussitôt, l'écran dit « Vous pouvez partir, sans envoi pour l'instant » (ou « Départ possible, envoi non garanti » si Drive n'a pas répondu) avec la raison, puis l'envoi part seul | La copie ne dépend jamais du réseau | [ ] |
| P12 4G seule | Wi-Fi coupé, **Sauvegarder et envoyer** sans « données mobiles », puis **Autoriser les données mobiles** | Avant le bouton, rien ne part (vérifier la consommation mobile de l'appli dans Android) ; après, l'envoi part | Le choix Wi-Fi seul. Avant : surveiller votre forfait | [ ] |
| P12 bis Retour au Wi-Fi seul | Lancer un envoi avec les données mobiles (Wi-Fi coupé), puis une nouvelle sauvegarde réglée sur Wi-Fi uniquement | En quelques secondes le débit tombe à zéro et le compteur de données mobiles de l'appli n'avance plus ; l'envoi reprend au retour du Wi-Fi. Quelques Ko (contrôle, choix des dossiers) restent possibles | Le choix protège le forfait ; impossible à prouver hors du téléphone. Avant : surveiller la consommation | [ ] |
| P13 Accord Google retiré | Sur le compte Google, retirer l'accès de l'appli, puis lancer une sauvegarde avec envoi | La copie se fait ; l'écran dit « À faire avant de partir » ou « L'envoi vers Drive ne suivra pas », avec **Se reconnecter à Drive** ou **Se connecter à Drive** ; après reconnexion, l'envoi part | Le jeton expiré. Avant : se connecter à la maison avant de partir | [ ] |
| P14 Reconnexion pendant une copie | Se reconnecter à Drive pendant la copie | La copie continue, l'envoi suit | Reconnexion sans perdre la copie | [ ] |
| P15 Envoi long | Plus de 2 h, écran éteint | Aucune demande de reconnexion | Le jeton se renouvelle seul | [ ] |
| P15 bis Reconnexion vraie | Onglet **Envoi** arrêté faute d'accord : **Se reconnecter à Drive**. Refaire en annulant l'écran de Google, puis en tournant le téléphone pendant cet écran | Après accord, l'envoi repart seul, sans autre appui ; après annulation, rien ne part et le bouton reste là | La reprise automatique. Avant : vérifier que l'envoi avance avant de ranger le téléphone | [ ] |
| P15 ter Arrêt par Samsung | Pendant un long envoi écran éteint, toucher « Arrêter » dans la liste des applis actives d'Android, puis rouvrir ; noter aussi si le téléphone coupe l'envoi de lui-même (chaleur, économie de batterie) | L'appli dit d'appuyer pour reprendre, et la reprise repart sans doublon | Android ne la relance pas seul. Avant : vérifier l'envoi à l'arrivée | [ ] |

### Batterie, cartes échangées, lecture

| N° | Gestes | Réussi si | Ce qu'il prouve, et quoi éviter avant | Fait et notes |
|---|---|---|---|---|
| P16 Batterie faible | Sous 20 %, hub sans alimentation, lancer un travail | Une notification « Batterie faible » avec sonnerie (une autre à 10 %) ; disparaît en rebranchant | Un hub qui recharge trop peu est vu comme « en charge » : surveiller le pourcentage | [ ] |
| P17 Autre carte | Après une sauvegarde complète de la carte A (vert), brancher la carte B jamais sauvegardée | Le vert disparaît en quelques secondes, « Ne pas formater », « Carte branchée : » avec le nom de B ; le bloc du bas dit « Dernière sauvegarde : une autre carte », puis « Au dernier contrôle : », sans coche verte ; une carte sans nom est dite « sans nom (numéro) » | Le vert vaut pour la carte branchée seulement | [ ] |
| P18 Deux cartes à la suite | Lancer B pendant l'envoi de A, tout laisser finir, rebrancher A | Deux copies vérifiées pour A | Chaque carte garde son bilan. Avant : ne formater qu'après avoir rebranché la carte | [ ] |
| P19 Carte échangée après l'analyse | **Analyser**, retirer, filmer, remettre. Refaire téléphone verrouillé pendant l'échange | L'appli demande une nouvelle analyse, ou le nouveau film est copié | Une analyse faite avant un retrait n'est plus réutilisée | [ ] |
| P19 bis Échange éclair | Carte à deux copies affichée (vert) : la retirer et en mettre une autre en moins de 3 secondes, si possible une copie conforme portant le même numéro | Le vert disparaît aussitôt | Cela suppose qu'Android annonce le retrait ; s'il se tait, l'ancien bilan peut tenir 60 secondes. Avant : toujours attendre le bilan après un échange | [ ] |
| P19 ter Lecteur qui décroche | Retirer la carte pendant « Lecture de la carte », 5 fois de suite | Arrêt avec « La carte ou le SSD se débranche à chaque lecture... », puis **Reprendre la sauvegarde** fonctionne | Pas de boucle sans fin avec un lecteur abîmé | [ ] |
| P20 Fichier effacé du SSD | Après une analyse, effacer depuis un ordinateur un fichier déjà sauvegardé, rebrancher, lancer | Il est recopié | L'index seul ne suffit pas à dire « déjà sauvegardé » | [ ] |
| P20 bis Relecture après mise à jour | Avec une carte déjà sauvegardée avec la version 0.7 (même SSD) : analyser, **Sauvegarder**, puis analyser encore | La première fois : « à copier ou à contrôler », aucun fichier recopié sur le SSD (même nombre de fichiers, pas de `_2`), puis le bilan revient ; la seconde fois : « Rien de nouveau » aussitôt. Noter la durée : ______ | La correction ne recopie rien. Avant : ne pas formater sur l'ancien bilan | [ ] |
| P21 Carte vide | Loquet ouvert puis fermé | Les deux fois « Rien à sauvegarder : cette carte est vide. » | Une carte vide n'est pas un vert | [ ] |
| P22 Plein soleil, thème clair | Lire à bout de bras pendant une copie, puis le bilan d'une carte à risque. Regarder le bandeau et la barre d'état en plein soleil (thème clair) et de nuit dehors (thème sombre) | Pourcentage et « Ne pas formater » lus en moins de 2 secondes ; la nuit, bandeau bleu nuit et pas d'éblouissement | La lisibilité dehors | [ ] |
| P23 Grande police | Police et affichage Android au maximum, parcourir Carte, « Carte analysée », Envoi ; puis TalkBack sur les réponses en grand | Rien de coupé, le bouton du bas reste visible, clavier ouvert compris ; la réponse est lue avant sa raison | L'ergonomie, avec aussi G1 à G9 | [ ] |
| P24 Gants, une main | Analyser, choisir l'intervention, démarrer | 3 essais sans appui raté | L'usage en montagne | [ ] |
| P25 Pas de faux « aucune carte » | Carte en place : ouvrir l'appli, changer d'onglet, revenir, choisir une autre carte dans la liste, plusieurs fois | « Aucune carte branchée » n'apparaît jamais ; au pire « Ne pas formater » puis « Lecture de la carte en cours. » avec un signe d'attente pendant quelques secondes | La réponse en grand est fiable. Avant : attendre qu'elle se stabilise | [ ] |

## 3. Cas rares et confort

| N° | Gestes | Réussi si | Fait et notes |
|---|---|---|---|
| R1 Vidéo de plus de 4 Go (SSD exFAT) | Sauvegarder | Un seul fichier, « Sauvegarde terminée » (la preuve de relecture du SSD n'a jamais pu être testée sans téléphone) | [ ] |
| R2 Copie du SSD abîmée | Après la copie, **avant** l'envoi, modifier un fichier du SSD depuis un ordinateur, puis envoyer | « Ce fichier du SSD n'est plus identique à celui de la carte... gardez la carte ». Refaire la sauvegarde : il est recopié à côté avec `_2`, envoyé, la carte passe à deux copies. L'abîmé reste sur le SSD : ne pas l'utiliser | [ ] |
| R3 Fichier en attente renommé sur le SSD | Le renommer depuis un ordinateur avant son envoi | Échec « Fichier introuvable sur le SSD. », les autres continuent | [ ] |
| R4 Fin d'année | Choisir le dossier « 2026 » puis « 2027 » dans les réglages, envoyer une intervention de 2026 | Elle arrive dans « 2026 » sans repasser par le choix du dossier (suppose que Google garde l'accès au premier, non vérifié) | [ ] |
| R5 Nouveau dossier hors envoi | Onglet **Envoi**, file vide, **Ranger dans Drive**, ouvrir le dossier de l'année, **Nouvelle intervention** | Visible dans Google Drive | [ ] |
| R6 Relance complète | Relancer un dossier déjà envoyé | Aucun nouveau fichier dans Drive | [ ] |
| R7 Temps restant | Écran verrouillé, regarder la notification au milieu d'un gros envoi, puis comparer avec l'onglet Envoi | Une seule durée, plausible, la même aux deux endroits, lisible sans déplier | [ ] |
| R8 Grande carte de photos | Envoyer beaucoup de photos, onglet **Carte** ouvert | La carte n'est pas relue à chaque fichier | [ ] |
| R9 TalkBack | Écouter le bilan d'une carte à risque | « Ne pas formater » est lu avant les détails | [ ] |
| R10 Carte intacte | Empreintes de la carte sur ordinateur avant et après tous les essais | Identiques : l'appli n'écrit jamais sur la carte (essai S9 des lots précédents) | [ ] |
| R11 Icônes | Regarder l'icône de l'appli et des notifications | Reconnaissables | [ ] |
| R12 Drive plein | Envoyer vers un Drive qui n'a plus de place (seulement si cela se présente) | L'envoi s'arrête et le dit, sans réessayer sans fin ; la carte reste « Ne pas formater » | [ ] |
| R13 Onglet Fichiers, supports changés | Onglet ouvert, changer de carte puis de SSD pendant la lecture | Les voyants et le contenu sont ceux du nouveau support (un changement peut mettre quelques secondes à se voir) | [ ] |
| R14 Nouveau téléphone (rare) | Transférer vers un autre téléphone avec Smart Switch, puis ouvrir l'appli | L'appli s'ouvre sans erreur ; refaire les réglages si elle le demande, ne rien supposer sauvegardé sans rebrancher la carte | [ ] |
| R15 Dossier d'arrivée supprimé | Envoyer un premier fichier, mettre le dossier d'arrivée à la corbeille dans Drive, puis envoyer la suite. Appuyer sur **Choisir un autre dossier**, désigner un nouveau dossier de l'année avec Google, puis **Envoyer ici** | L'écran dit que le fichier déjà arrivé ne compte plus comme copie, de ne pas formater sa carte et de sortir ce dossier de la corbeille. La liste est gardée et arrive dans le nouveau dossier, une seule intervention, aucun fichier en double. La sauvegarde suivante y va aussi | [ ] |
| R16 Téléphone plein (rare) | Remplir le stockage du téléphone, ouvrir l'appli, **Sauvegarder et envoyer** une petite carte ; libérer de la place, analyser de nouveau, envoyer | Les fichiers sont sur le SSD ; l'écran dit « La file d'envoi ne s'ouvre pas... La copie vers le SSD marche quand même. » et « Ne pas formater » ; ensuite l'envoi est proposé, sans rien recopier. Un téléphone plein n'empêche pas toujours la file de s'ouvrir : le message peut ne pas apparaître | [ ] |
| R17 Ligne des supports | Après une sauvegarde, onglet **Carte** : toucher « Carte et SSD branchés », puis la toucher de nouveau ; débrancher le SSD | La ligne s'ouvre sur carte, SSD et Drive, chacun avec **Changer** ou **Choisir**, puis se referme ; SSD retiré, elle dit « SSD pas branché » avec un triangle orange | [ ] |
| R18 Mauvais SSD | Carte déjà sauvegardée, brancher et choisir un autre SSD | « Ne pas formater », la ligne dit « Carte branchée, autre SSD » ; bouton plein **Changer de SSD**, **Analyser quand même** en dessous | [ ] |
| R19 Support douteux | Choisir comme SSD un support vide, ou dont le nom n'est pas celui du SSD | La question nomme le support ; bouton plein **Choisir un autre support**, **C'est le SSD, écrire dessus** en contour. Ne confirmez que si c'est bien le SSD | [ ] |
| R20 Batterie et notifications | Ouvrir les réglages ; couper les notifications de l'appli dans Android, puis revenir et lancer une copie | Sections « Notifications » et « Batterie » (niveau affiché) ; notifications coupées, l'appli le dit, ne promet plus de son et propose **Autoriser les notifications** | [ ] |
| R21 SSD plein | Analyser une carte plus grosse que la place libre du SSD ; appuyer sur **Changer de SSD**, annuler le choix, puis recommencer et choisir un autre SSD | Bloc rouge « Le SSD n'a plus assez de place », « Pas assez de place sur le SSD » au-dessus du bouton plein **Changer de SSD**. Choix annulé : on reste sur l'écran. SSD choisi : retour à l'accueil de l'onglet Carte, avec le nouveau SSD, pour analyser de nouveau | [ ] |
| R22 Signe neutre | Onglet **Fichiers**, carte jamais sauvegardée, SSD branché ; puis la sauvegarder et revenir | Avant : trois points gris pour Disque, jamais une croix ni une coche. Pendant : le fichier en cours clignote, les suivants restent gris. Après : coches vertes. Un fichier d'essai supprimé ensuite du SSD montre une croix rouge après **Actualiser** | [ ] |
| R23 Retrait annulé | Pendant l'envoi d'une vidéo, menu de la ligne, **Retirer de la file**, puis **Annuler** ; recommencer sans annuler | Annulé : la ligne revient à sa place et l'envoi reprend, un seul exemplaire dans Drive. Sinon le fichier reste sur le SSD et la carte reste « Ne pas formater » | [ ] |
| R24 Boutons de notification | Pendant un gros envoi, téléphone verrouillé : **Mettre en pause**, attendre une minute, **Reprendre**. Refaire après avoir fermé l'appli depuis les applis récentes | L'envoi s'arrête, « Envoi en pause » et le reste s'affichent ; il repart où il en était. Si Android refuse, la notification dit d'ouvrir l'appli : noter dans quel cas | [ ] |
| R25 Pause gardée | **Mettre en pause** depuis la notification, couper puis remettre le Wi-Fi, redémarrer le téléphone | Rien ne repart tout seul ; après le redémarrage et le premier déverrouillage, sans ouvrir l'appli, la notification « Envoi en pause » revient (noter le délai : ______) ; l'onglet **Envoi** dit que la pause vient de vous | [ ] |
| R26 Pause et mise à jour | **Mettre en pause** depuis la notification, installer une nouvelle version de l'appli par-dessus, sans l'ouvrir | « Envoi en pause » revient en une minute au plus et rien ne repart ; **Reprendre** continue l'envoi, ou la notification dit d'ouvrir l'appli | [ ] |

Attention aux numéros : R1 à R21 de cette page ne sont pas les R1 à R11 de la fiche du
[lot 5](android-lot-5-essais.md).

Restent aussi, sans doublon ici : les essais du [lot 1](android-lot-1-essais.md) encore ouverts (B4, B6, B7,
A2 point 2, A3 à A9, dont la tenue de la connexion Google plus de 7 jours), et dans la fiche des
[lots 2 à 4](android-lots-2-3-4-essais.md) l'envoi d'au moins 40 Go (E3), la comparaison de vitesse (E10, P2),
l'ordre de copie (O1 à O4) et l'onglet Fichiers (F1 à F8).

## Ce qu'aucun essai ne lèvera

Des limites à garder en tête, même après tous les essais (détail dans
[l'état du cahier des charges](android-etat-du-cahier-des-charges.md)) :

- Un fichier supprimé ou modifié **directement dans Google Drive** ne fait pas repasser la carte à « Ne pas
  formater ». L'onglet **Fichiers** montre alors le voyant Cloud rouge.
- Sur la même carte, un fichier remplacé par un autre de même nom, même taille et date identique à la
  milliseconde serait pris pour l'ancien. De même pour deux cartes de même nom prises l'une pour l'autre.
- Un fichier sans date sur la carte : elle n'est jamais dite formatable (voulu).
- Un fichier du SSD modifié sans changer de taille n'est repéré que quand l'envoi le relit.
- Une carte dont un dossier ne se lit pas peut sembler plus petite qu'elle n'est : **comparez toujours le
  nombre de fichiers avec l'appareil**.
