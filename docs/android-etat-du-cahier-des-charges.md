# Appli Android : où en est-on, exigence par exigence

- **Date de la lecture :** 30 décembre 2026.
- **Version lue :** branche `claudeju/festive-mccarthy-jvp4rc`, commit `a2c565d` ; puis, pour le lot 5 seulement, branche
  `claude/nuit-lot5-integre`, version `0.9.0-lot5` (`versionCode` 10).
- **Méthode :** lecture du code de `android/core` et `android/app` et de leurs tests. Rien n'a été compilé ni
  essayé sur un téléphone pour ce document. Les essais à faire sont dans
  [`android-essais-telephone.md`](android-essais-telephone.md).

## Résumé

1. **Données, avant tout :** rien de cette version n'a été essayé sur un téléphone, une carte, un SSD ni le Drive réels. Ne pas formater une carte sur la foi de l'appli avant l'essai de confiance.
2. **Données :** le bilan « deux copies » est gardé pour chaque carte du SSD et recalculé à chaque branchement, mais il ne réinterroge pas Drive : un fichier supprimé ensuite dans Drive ne se voit pas sur l'écran Carte.
3. **Données :** après la mise à jour, chaque carte déjà connue est relue une fois en entier (sans recopie) avant de retrouver son bilan.
4. **Temps perdu :** il faut toucher le téléphone après un redémarrage ou une appli fermée pendant la copie, et après un support absent plus de 30 minutes pendant la copie.
5. **Temps perdu :** pas de sous-dossier libre (`Jour3`) sur le SSD.
6. **Confort :** ralentissements non expliqués, pas de conseil « câble ou hub » si la copie est lente.
7. **Acquis (dans le code et les tests) :** carte en lecture seule, copie avec relecture, reprise sans recopie, aucun écrasement, file d'envoi durable, empreinte comparée à Drive et à la carte, contrôle avant de partir, alerte batterie, rangement dans Drive qui ne fausse pas le bilan.

## Ce que la nuit du 29 au 30 décembre 2026 a changé

- **Bilan par carte** : chaque carte du SSD a le sien, et seule la carte branchée et relue peut être dite
  formatable (`core:backup/CardBalance.kt`, `CardBook.kt`, `app:backup/CardVerdict.kt`).
- **Aucun faux succès** : un fichier du SSD différent de la carte n'est pas envoyé comme bon ; la copie abîmée est
  refaite à côté depuis la carte (`core:drive/DriveUpload.kt`, `core:queue`).
- **Relecture des moteurs** : fichiers jumeaux de la carte tous relus, bilan effacé dès qu'un support bouge,
  arrêt après 5 débranchements sans progrès, index conservé pour un dossier illisible un instant, fiches de cartes
  illisibles signalées (`core:index/ImportPlan.kt`, `core:backup`, `app:copy/UnplugWatcher.kt`, `app:backup`).
- **Relecture de l'envoi** : « Wi-Fi uniquement » coupe un envoi parti en données mobiles, ligne illisible gardée en
  échec, fichier abîmé non renommé signalé, temps restant unique (`core:queue`, `app:send`, `app:run`).
- **Essais aléatoires** : un fichier jamais copié ne peut plus passer pour sauvegardé (champ `cardPath` de l'index) ;
  2 000 histoires sans envoi et 200 avec envoi jouées à chaque `:core:test`, six promesses contrôlées à chaque
  étape (`core/src/test/.../invariants/`). Réserves : l'enchaînement propre à l'appli est recopié dans `Scenario.kt`,
  pas exécuté ; l'envoi pendant la copie n'est pas joué ; rien de ce qui dépend d'Android ou du matériel.
- **Copie sans la file d'envoi** : analyse, copie, reprise et bilan marchent même si la file ne s'ouvre pas
  (`app:backup/BackupJob.kt`, `QueueFeeder.kt`).
- **Présentation des écrans retouchée** (`docs/android-design-corrections.md` : constat, correction, preuve), sans
  changement des règles de sauvegarde. Tests automatiques rapportés à `a2c565d` : 409 pour `core`, 195 pour `app`.
- **Avant de partir** : « Sauvegarder et envoyer » contrôle l'accord Google, le dossier et le réseau sans retarder
  la copie (`app:send/SendCheck.kt`, `app:backup/DepartureNotice.kt`).
- **Pannes** : jeton refusé, Wi-Fi seul, coupures, liste Drive en retard (pas de doublon), SSD absent longtemps.
- **Confort** : alerte batterie, temps restant sur la vitesse récente, dossier de l'année de l'intervention,
  « Créer un dossier dans Drive » depuis l'onglet Envoi vide, échecs en tête de l'onglet Envoi.
- **Présentation** : charte ESAM, thèmes clair et sombre, grandes polices, réponse en grand titre, envoi qui reprend seul après
  reconnexion (`PRODUCT.md`, `DESIGN.md`).
- **Rien n'a été essayé sur un téléphone.**

Lot 5, relié aux écrans dans la version `0.9.0-lot5` : rangement dans Drive (`app:desk`), courbe et comparaison dans
l'historique. Essais : `docs/android-lot-5-essais.md`, notés « lot 5 R5 »...

## Comment lire les tableaux

- **Fait et testé** : le code le fait, et un test automatique le vérifie (avec de faux supports et un faux Drive).
- **Fait, sans test** : le code le fait, aucun test ne le vérifie directement. Cela comprend la plupart des écrans
  et des services Android.
- **Logique écrite, pas reliée aux écrans** : le calcul existe dans `android/core`, rien dans l'appli ne l'appelle.
- **Partiel** : une partie manque ; la case « Où » dit laquelle.
- **Absent** : rien dans le code.

Chemins raccourcis : `core:` = `android/core/src/main/kotlin/fr/julok/esamsauvegarde/core/`,
`app:` = `android/app/src/main/kotlin/fr/julok/esamsauvegarde/`. Les tests sont dans les dossiers `src/test` voisins.
Essais : C, P1 à P24 et R dans `docs/android-essais-telephone.md` (notés « fiche C1 », « fiche P9 »...) ; B et A dans
`docs/android-lot-1-essais.md` ; G, S, O, E, T, P et F sans le mot « fiche » dans `docs/android-lots-2-3-4-essais.md`.

## 5.1 Intervention

| Exigence | État | Où | Reste à prouver sur le téléphone |
|---|---|---|---|
| Nom `AAAA-MM-JJ Animal - Commune` | Fait et testé | `core:naming` ; `NamingTest`, « nom du brief » | S1 |
| Date préremplie (prise de vue la plus fréquente), modifiable | Fait et testé | `core:naming`, `app:ui/InterventionFields.kt` ; `DatesTest` | aucun essai prévu |
| Aperçu du nom complet avant création | Fait, sans test | `app:backup/PreparedScreen.kt`, `app:send/DestinationScreen.kt` | G4 |
| Proposer les interventions récentes, d'abord même date ou trois jours avant | Partiel : sur le SSD, seules celles de la même date ou des trois jours avant sont proposées, pas les autres récentes | `core:backup/BackupPlan.kt` (`nearby`) ; `NamingTest`, « dossiers du jour et des trois jours precedents » | aucun essai prévu |
| Bouton « Nouveau dossier » toujours visible au choix de la destination, à tout niveau | Partiel : seulement sur l'écran de destination Drive. Sur le SSD, aucun sous-dossier libre, seul le nom de l'appareil | `app:send/DestinationScreen.kt` ; absent de `app:backup/PreparedScreen.kt` | E2 (Drive seulement) |
| Aucun sous-dossier par jour créé ou proposé d'office | Fait, sans test | aucun code n'en crée | aucun essai prévu |
| Même nom sur le SSD et sur le Drive | Partiel : vrai avec « Sauvegarder et envoyer » ; depuis l'onglet Envoi, le nom est libre | `app:backup/QueueFeeder.kt` ; `QueueFeederTest` | T1 |

## 5.2 Sauvegarde de la carte vers le SSD

| Exigence | État | Où | Reste à prouver sur le téléphone |
|---|---|---|---|
| Fonctionne sans réseau | Fait, sans test | `app:backup/BackupJob.kt` (la copie n'utilise pas le réseau) | fiche P11 |
| SHA-256 pendant la copie, puis relecture sur le SSD | Fait et testé | `core:backup/BackupRunner.kt`, `core:copy/CopyEngine.kt` ; `BackupRunnerTest`, « carte entiere copiee, verifiee et notee dans l'index en deux exemplaires » | B1, B2, S1 |
| « Terminée » seulement sans échec, illisible ni oubli | Fait et testé | `core:backup/BackupRunner.kt` ; « fichier illisible, sauvegarde incomplete et vol nomme » | B7, S1 |
| Déjà sauvegardé : non recopié, après contrôle sur le SSD | Fait et testé : écarté sans lecture seulement si ce fichier précis (carte, chemin, taille, date exacte) a déjà été contrôlé ; sinon relu et reconnu par son contenu | `core:index/ImportPlan.kt` (`planCard`), `core:backup/BackupRunner.kt` ; `InvariantsTest` | S2, S3, fiche P20 bis |
| Même nom, contenu différent : suffixe, aucun écrasement | Fait et testé | « meme nom et contenu different, suffixe sans ecraser » | S10 |
| Débranchement : message clair puis reprise sans recopier | Fait et testé pour la reprise ; au-delà de 30 minutes il faut toucher « Reprendre la sauvegarde » | `app:backup/BackupJob.kt` ; « carte debranchee puis rebranchee, reprise sans recopier et bilan complet » | fiche P1, P2 ; S4, S5 |
| Refuser la carte à la place du SSD, et l'inverse | Fait et testé | `core:copy/VolumeRules`, `app:copy/CopyModel.kt` ; `VolumeRulesTest`, « choix dangereux refuses » | S8, B5 |
| Choisir par quoi commencer (date, vidéos ou photos, caméra) | Fait et testé | `core:backup/CopyOrder`, `OrderSection` ; `CopyOrderTest`, `OrderSectionTest`, « les fichiers choisis passent d'abord, puis tout le reste » | O1 à O4 |

## 5.3 Envoi vers Drive

| Exigence | État | Où | Reste à prouver sur le téléphone |
|---|---|---|---|
| Dossier complet en un seul choix, avec sous-dossiers | Fait et testé | `core:queue/SendPlan.kt` ; `SendPlanTest`, `QueueRunnerTest`, « arborescence complete envoyee... » | E1 |
| Recréer le dossier (d'office) ou envoyer seulement le contenu | Fait et testé | `core:queue`, `app:send` ; `SendPlanTest` | E1 |
| Plusieurs dossiers, fichiers décochables | Fait et testé | `core:queue/SsdBrowse`, `app:send` ; `SsdBrowseTest` | E1 |
| Fichiers isolés, « Tout sélectionner » | Fait, sans test (écran) | `app:send` ; `SsdBrowseTest` pour la logique | aucun essai prévu |
| Nombre de fichiers et volume avant de démarrer | Fait, sans test (écran) | `app:send`, `core:queue/SendPlan.kt` | E1 |
| Barre totale en volume, en haut de l'écran et dans la notification | Partiel : en haut sur l'onglet Envoi, simple rappel en bas des autres onglets | `app:ui/RunPanel.kt`, `app:ui/EsamRoot.kt`, `app:run/RunNotifications.kt` | E9, G5, G9 |
| Fichiers, volume, débit, temps restant, échecs à côté | Fait, sans test sur téléphone | `app:run/RunTexts.kt`, `app:run/RunNotifications.kt`, `app:ui/RunPanel.kt` | E9, fiche R7 |
| Progression par fichier, échecs d'abord | Fait, sans test (écran) | `app:send` | E1 |
| Barre propre à la copie carte vers SSD | Fait, sans test (écran) | `app:ui/RunPanel.kt`, `app:backup` | G5, G6 |
| Réessai automatique, délai croissant, dernier passage | Fait et testé | `core:queue/QueueRunner` ; « essais epuises, un dernier passage... » | E4 |
| Échec qui demande une action : le dire sans réessayer sans fin | Fait et testé | `core:queue` ; `QueueRunnerTest`, « Drive plein... », « SSD debranche... » | E5 |
| « Relancer » par fichier et « Relancer tous les échecs » | Fait et testé (logique), bouton global montré seulement s'il y a du travail en file | `core:queue`, `app:send` ; `QueueRunnerTest` | aucun essai prévu |
| Relance depuis le dernier octet confirmé | Fait et testé | `core:drive/ResumableUploader.kt` ; `DriveUploadTest`, « processus tue puis relance depuis l'etat enregistre » | E4, A4 |
| File en base locale, survit à la fermeture et au redémarrage | Fait et testé (relecture) ; le redémarrage réel reste à voir | `app:send/QueueDatabase.kt` ; `AppSmokeTest`, « file relue a l'identique apres fermeture » | E6, A6 |
| États : attente, cours, pause, vérification, terminé, échec | Fait et testé ; la pause vaut pour toute la file, pas par fichier | `core:queue` ; `QueueRunnerTest` | E8 |
| Actions : pause, reprise, annulation, relance | Fait ; testé pour les boutons de la notification. Limite : l'appli répond à Android en 8 secondes au plus, même si l'ordre n'est pas fini ; ce délai n'a pas d'essai et ne se voit pas sur le téléphone | `app:send/SendModel.kt`, `app:send/SendOrderReceiver.kt` ; `SendOrdersTest` | E8, P6, P7, T5, R24 à R26 |
| Dossier d'arrivée perdu ou refusé : la liste continue ailleurs | Fait et testé, histoires aléatoires comprises ; le choix de Google reste à voir | `core:queue` (`retarget`), `app:send/SendModel.kt` ; `QueueRunnerTest`, `SendScreensTest` | R15 |
| Pause et reprise depuis la notification | Fait et testé ; reprise appli fermée à voir sur le téléphone, Android peut la refuser | `app:send/SendOrderReceiver.kt` ; `SendOrdersTest` | R24 |
| Retrait d'un fichier, annulable quelques secondes | Fait et testé, histoires aléatoires comprises | `core:queue` (`restore`), `app:send/SendScreen.kt` ; `QueueRunnerTest`, `SendScreensTest` | R23 |
| Coupure réseau : reprise automatique | Fait et testé | `DriveUploadTest`, « changement de reseau reprend aussitot » ; `QueueRunnerTest`, « sans reseau, aucun fichier n'est declare en echec » | E4, A4 |
| SSD débranché : pause, notification, reprise au rebranchement | Fait et testé pour la pause ; reprise seule jusqu'à 30 minutes, puis un appui | `app:send/SendJobService.kt` ; « SSD debranche... » | fiche P7, P8 |
| Un échec ne bloque pas les suivants | Fait et testé | `QueueRunnerTest` | aucun essai prévu |
| Cause de chaque échec en français simple | Fait et testé | `core:drive` (erreurs), `app:copy/CopyMessages.kt` ; `QueueRunnerTest`, `DriveUploadTest` | E5 |

## 5.4 Vérification de bout en bout

| Exigence | État | Où | Reste à prouver sur le téléphone |
|---|---|---|---|
| « Envoyé » seulement si l'empreinte de Drive est identique | Fait et testé | `core:drive/DriveUpload.kt` ; `DriveUploadTest`, « empreinte differente » | E1, A3 |
| Copies vérifiées par carte : aucune, une, deux | Fait et testé : un bilan par carte du SSD, et un envoi qui finit après la sauvegarde suivante est compté. Les envois de l’onglet Envoi ne comptent pas : il faut « Envoyer N fichiers vers Drive » depuis l’onglet Carte | `core:backup/CardBalance.kt`, `CardBook.kt`, `app:backup/BackupMemory.kt`, `app:backup/NothingNewScreen.kt` | fiche C4, P17, P18 |
| « Ne pas formater » tant qu'il n'y a pas deux copies ; jamais de formatage | Fait et testé. La carte branchée est relue ; une carte débranchée n’a jamais le feu vert. Drive n’est pas réinterrogé | `core:backup/CardBalance.kt`, `app:backup/CardVerdict.kt` ; `CardSafetyTest` | fiche C1, C5, P17, P19, P21 |
| Relancer un dossier envoyé n'envoie que les nouveaux fichiers | Fait et testé | `QueueRunnerTest`, « relancer un dossier deja envoye n'envoie que les nouveaux fichiers » | E7 |
| Vol incomplet : nommer la caméra ou le `.SRT` manquant à l'arrivée | Fait et testé : nommés à la fin de la sauvegarde (échecs, non prouvés, restants, illisibles) puis de l’envoi (« dans Drive ») | `core:backup/Flights.kt`, `app:backup/BackupJob.kt`, `app:backup/BackupMemory.kt`, `app:send` | aucun essai prévu |
| Sur Drive, seuls les envois de l'appli sont reconnus (limite) | Fait, sans test : limite respectée et écrite dans les essais | `core:drive/DriveClient.kt` | F8 |

## 5.5 Rangement dans Drive

| Exigence | État | Où | Reste à prouver sur le téléphone |
|---|---|---|---|
| Dossier de l'année désigné une fois par an, puis proposé | Fait, sans test sur le vrai Drive : un rappel s'affiche au changement d'année, et un envoi va dans le dossier de l'année de l'intervention s'il a déjà été désigné | `app:drive/DriveStore.kt` (`folderFor`), `core:drive/YearFolder.kt`, `app:copy/SupportLines.kt` | A1, fiche R4 |
| Intervention d'un autre bénévole : choisie dans le sélecteur, gardée en favori | Fait. Choix chez Google sans test ; favori comme nouvelle arrivée testé | `app:desk/DeskModel.kt` (`addFavorite`), `app:send/SendModel.kt` (`openFavorite`, `moveHere`) ; `SendScreensTest` | lot 5 R9, R10, R10b |
| « Nouveau dossier » utilisable hors d'un envoi | Fait et testé : dans « Ranger dans Drive », avec « Nouvelle intervention » dans le dossier de l'année | `app:desk` ; `DeskScreensTest` | lot 5 R1b, R4 |
| Sous-dossier créé dans Google Drive : à désigner une fois | Fait, sans test : « Ajouter un dossier existant » | `app:desk/DeskModel.kt` (`addFavorite`) | lot 5 R9 |
| Sous-dossier créé dans l'appli visible tout de suite | Fait, sans test sur le vrai Drive | `core:drive/DriveClient.kt` ; `DriveClientTest`, « dossier cree dans un Drive partage » | E2 |
| Navigation et recherche, favoris et récents | Fait et testé, sauf la recherche depuis l'écran (testée dans le coeur) | `app:desk`, `app:files` ; `DeskScreensTest`, `DriveOrganizerTest`, `FilesTest` | F2, lot 5 R1, R2 |
| Renommer, sélection multiple, déplacer les fichiers envoyés | Fait et testé ; le bilan de la carte et « déjà dans Drive » n'en sont pas faussés | `app:desk`, `core:drive/DriveOrganizer.kt`, `core:queue/Destination.kt` ; `DeskScreensTest`, `DriveOrganizerTest`, `QueueRunnerTest` | lot 5 R3, R4, R4b |
| Bouton « Ouvrir dans Google Drive » | Fait, sans test de l'ouverture | `app:desk/DeskScreen.kt`, `core:drive/DriveOrganizer.kt` (`webAddress`) | lot 5 R11 |
| Corbeille seulement, avec confirmation, et la carte repasse à « Ne pas formater » | Fait et testé : la fiche est corrigée avant la demande à Google | `app:backup/Withdrawn.kt`, `core:drive/DriveOrganizer.kt`, `core:backup/CardBook.kt` ; `DeskScreensTest`, `DriveOrganizerTest`, `WithdrawnCopiesTest` | lot 5 R5 à R7c |

## 5.6 Vitesse de transfert

| Exigence | État | Où | Reste à prouver sur le téléphone |
|---|---|---|---|
| Vitesse actuelle lissée, à l'écran et dans la notification | Fait et testé (calcul) | `core:metrics` (`SpeedTracker`), `app:run/RunTexts.kt` ; `SpeedTrackerTest` | G5 |
| Courbe depuis le début, moyenne et maximum, pauses et échecs visibles | Partiel : courbe et valeurs présentes, moyenne et maximum repliées sous « Vitesse et température » | `app:ui/SpeedChart.kt`, `app:ui/RunPanel.kt` ; `SampleHistoryTest` | aucun essai prévu |
| Réseau utilisé indiqué sur la courbe d'envoi | Fait, sans test | `app:ui/SpeedChart.kt`, `app:ui/RunPanel.kt` (file d'envoi comprise) | aucun essai prévu |
| Copie et relecture distinguées sur la courbe | Fait, sans test | `app:ui/SpeedChart.kt` | aucun essai prévu |
| Expliquer les ralentissements, sur une frise commune (température, réseau, fichier, volume) | Partiel : température et mesures enregistrées, avertissement si le téléphone chauffe ; aucune cause donnée, fichier en cours absent de la frise | `app:ui/RunPanel.kt`, `core:metrics` | P8 (chaleur seulement) |
| Historique : courbe, durée, volume, vitesse moyenne de chaque transfert | Fait et testé | `app:ui/HistoryScreen.kt`, `app:ui/CompareScreen.kt`, `core:journal/RunComparison.kt` ; `HistoryScreensTest`, `RunComparisonTest` | lot 5 H2 à H4 |
| Temps restant calculé sur la vitesse récente | Fait, sans test sur téléphone : un seul calcul sur les dernières minutes, partout | `app:run/RemainingTime.kt`, `app:run/RunTexts.kt`, `app:send/QueueHeader.kt` | G6, fiche R7 |
| Mesures locales, sans GPS, une par seconde au plus | Fait et testé (rythme) ; aucune permission de position | `core:metrics` ; `SampleHistoryTest` | aucun essai prévu |

## 5.7 Réseau et batterie

| Exigence | État | Où | Reste à prouver sur le téléphone |
|---|---|---|---|
| Choix par envoi : Wi-Fi seul, ou avec données mobiles | Partiel : le choix existe, mais il vaut pour toute la file et non pour un envoi donné | `app:send`, `app:drive/JobNetwork.kt` | T2 (sans réseau seulement) |
| Pas de plafond de données mobiles | Fait, sans test | aucun plafond dans le code | aucun essai prévu |
| Alerte batterie faible et hub non alimenté | Fait et testé (calcul) ; notification à 20 % puis 10 % sans recharge | `core:metrics/BatteryWatch.kt`, `app:run/BatteryAlert.kt` ; `BatteryWatchTest` | fiche P16 |

## 5.8 Usage en voiture

| Exigence | État | Où | Reste à prouver sur le téléphone |
|---|---|---|---|
| Aucune action après le lancement | Partiel : il en faut après un redémarrage ou une appli arrêtée pendant la copie (la copie ne repart pas seule), après 30 minutes sans support pendant la copie, ou si Google redemande l’accord | `app:backup` (service de copie `START_NOT_STICKY`), `app:send/SendJobService.kt` | T1, T3, fiche P4, P6 |
| Aucune fenêtre bloquante pendant copie et envoi | Fait, sans test : des confirmations seulement après un appui | `app:ui`, `app:send` | T1 |
| Son seulement en fin d'étape ou si une action est indispensable | Fait, sans test | `app:run/RunNotifications.kt` | T1, E5 |

## 6. Règles de sécurité des données

| Exigence | État | Où | Reste à prouver sur le téléphone |
|---|---|---|---|
| Carte en lecture seule, sans exception | Fait et testé | `app:copy/CopyModel.kt` (`pickCard` ne garde que la lecture), interface sans écriture dans `core:storage` ; `VolumeRulesTest` | S9, B10 |
| SSD : ajout seulement, sauf l'index et la copie incomplète de l'appli | Fait et testé. Index et fiches des cartes en deux exemplaires, réécrits sur place | `app:copy/Ssd.kt`, `core:storage/Storage.kt`, `core:backup/CardBook.kt` ; `SsdStoreTest` | S10, B9 |
| Drive : aucune suppression définitive | Fait et testé | aucune suppression dans `core:drive/DriveClient.kt` ; corbeille seule dans `DriveOrganizer.kt` ; `DriveOrganizerTest` | aucun essai prévu |
| Aucun serveur intermédiaire | Fait, sans test | `core:drive` parle directement à Google | aucun essai prévu |
| Aucun secret, compte ou identifiant de dossier dans le dépôt ni les journaux | Fait et testé (journaux) | `core:journal` (`Redactor`) ; `RedactorTest` | aucun essai prévu |

## 7. Choix techniques

| Exigence | État | Où | Reste à prouver sur le téléphone |
|---|---|---|---|
| Kotlin, Compose, Material 3, `minSdk 34` | Fait, sans test | `android/app/build.gradle.kts` | aucun essai prévu |
| Carte et SSD par Storage Access Framework, en flux | Fait et testé | `app:copy`, `app:backup` ; `SsdStoreTest`, « sauvegarde complete, de la carte au SSD » | B1, S1 |
| Carte : lecture seule gardée, interface sans écriture | Fait, sans test sur la permission | `app:copy/CopyModel.kt` | S9 |
| Copie en service de premier plan `dataSync` | Fait, sans test | service de copie dans `app:copy` | S1, P8 |
| Envoi par transfert lancé par l'utilisateur (UIDT), état enregistré souvent | Fait, sans test pour le service | `app:send/SendJobService.kt` ; `QueueRunnerTest` pour l'état | E3, E6 |
| API Drive v3, envoi avec reprise, une requête en flux, reprise à l'octet confirmé | Fait et testé | `core:drive/ResumableUploader.kt` ; `DriveUploadTest` | A3, E4 |
| Repli par blocs de 256 Kio si le réseau coupe trop | Absent | `core:drive/ResumableUploader.kt` (une seule requête) | aucun essai prévu |
| Adresse de session enregistrée, session expirée : recommencer ce fichier seul | Fait et testé | `DriveUploadTest`, « session expiree... » | aucun essai prévu |
| Plusieurs envois simultanés, nombre ajusté | Fait et testé | `core:queue/ParallelLimit` ; `ParallelLimitTest` | E10 |
| Drive partagé sur tous les appels | Fait et testé | `core:drive/DriveClient.kt` ; `DriveClientTest` | A2 |
| Base Room ; réglages DataStore | Partiel : Room pour la file, mais les réglages sont des fichiers privés écrits en entier, pas DataStore (sans conséquence pour l'usage) | `app:send/QueueDatabase.kt`, `app:drive/DriveStore.kt` | aucun essai prévu |
| Build GitHub Actions, puis tests internes Google Play, sans casser le web | Partiel : compilation et tests en CI ; aucune diffusion Play, APK signé à la main | `.github/workflows/android.yml`, `docs/android-diffusion-google-play.md` | aucun essai prévu |
| Français, aucun tiret cadratin ni demi-cadratin | Fait et testé | `npm run check:typo` en CI | aucun essai prévu |

## 7.1 Vitesse

| Exigence | État | Où | Reste à prouver sur le téléphone |
|---|---|---|---|
| Lire, hacher, écrire en parallèle avec de gros tampons | Fait et testé (la taille n'a pas été choisie par la mesure) | `core:copy/CopyEngine.kt` ; `CopyEngineTest` | B1 |
| Accès direct par descripteur, sans copie intermédiaire | Fait, sans test | `app:copy/DescriptorChannels.kt` | B1 |
| SHA-256 accéléré par le processeur | Fait, sans test : `MessageDigest` d'Android, gain non mesuré | `core:copy/CopyEngine.kt`, `core:backup/BackupRunner.kt` | B1 |
| Relire un fichier pendant que le suivant se copie, si la mesure le confirme | Absent : un fichier après l'autre | `core:backup/BackupRunner.kt` | aucun essai prévu |
| Prouver que la relecture vient du SSD | Fait et testé (règle) ; la lecture réelle reste à voir | `app:copy/DescriptorChannels.kt` (`DeviceReader`), `core:copy` ; `BackupRunnerTest`, « relecture non prouvee... » | B1, B2 |
| Parcourir la carte une seule fois | Partiel : une reprise et l'onglet Fichiers la parcourent de nouveau | `app:backup/BackupJob.kt`, `app:files/FilesModel.kt` | aucun essai prévu |
| Plusieurs envois en parallèle, ajustés pendant le transfert | Fait et testé | `core:queue/ParallelLimit` ; `ParallelLimitTest` | E10 |
| Comparer HTTP/2 et HTTP/1.1, garder le plus rapide | Absent : HTTP/1.1 imposé, sans comparaison | `core:drive/DriveClient.kt` (`newHttpClient`) | aucun essai prévu |
| Petits fichiers envoyés à côté des grosses vidéos | Fait et testé | `core:queue/QueueRunner` ; `QueueRunnerTest` | aucun essai prévu |
| Ralentir sur 403 et 429, puis réaccélérer | Fait et testé | `core:queue/ParallelLimit` ; `ParallelLimitTest` | aucun essai prévu |
| Mesurer si l'envoi ralentit la copie, priorité à la copie | Partiel : option coupée d'office, aucune mesure ni priorité automatique quand elle est activée | `app:send/SendJobService.kt` | P2 |
| Surveiller la température | Fait, sans test : un seul envoi à la fois si le téléphone chauffe, et avertissement | `app:send/SendJobService.kt`, `app:ui/RunPanel.kt` | P8 |
| Objectifs : copie à 80 % de la carte, envoi au niveau de l'appli Drive | Absent : jamais mesurés | à mesurer | E10, A9, P2 |
| Noter les mesures dans `docs/`, à chaque lot | Absent | aucun relevé dans `docs/` | aucun essai prévu |
| Copie anormalement lente : le signaler et conseiller de vérifier câble, hub, lecteur, carte | Absent (le conseil « câble, hub » n'apparaît que sur une erreur) | `app:copy/CopyMessages.kt` | aucun essai prévu |

## 8. Autorisation Google

| Exigence | État | Où | Reste à prouver sur le téléphone |
|---|---|---|---|
| Projet Google Cloud sur le compte personnel, External, In production, deux API | Fait, sans test : réglage hors du code, décrit pour Julok | `docs/android-lot-1-essais.md` | A1, A8 |
| Connexion avec le compte ESAM, message si l'organisation bloque | Fait, sans test | `app:drive/GoogleAuth.kt` | A1 |
| Accès `drive.file` uniquement | Fait, sans test | `app:drive/GoogleAuth.kt` (seule portée demandée) | A1 |
| Sélecteur Google avec choix de dossier | Fait, sans test | `app:drive/GoogleAuth.kt` | A1 |
| Point 1 : le dossier « 2026 » accepte créations et envois | Fait, sans test : l'essai le contrôle | `app:drive` (essai Drive) | A2 |
| Point 2 : cela marche dans le Drive partagé | Fait et testé avec un faux Drive | `DriveClientTest`, « dossier cree dans un Drive partage » | A2 (point 2 encore à faire) |
| Point 3 : l'autorisation tient plus de 7 jours | Fait, sans test : l'essai le contrôle | `app:drive` (essai Drive) | A8 |
| Point 4 : le jeton se renouvelle seul, écran éteint | Fait et testé (renouvellement) | `DriveUploadTest` (jeton renouvelé sur 401) | A7 |
| Détecter une autorisation expirée ou retirée avant de lancer un envoi | Fait et testé avec un faux Drive : contrôle avant « Sauvegarder et envoyer » et au choix de la destination | `app:send/SendCheck.kt`, `app:backup/BackupModel.kt` | fiche C2, P13 |

## 11. Critères d'acceptation

Aucun n'est coché dans le cahier des charges. D'après `docs/android-lots-2-3-4-essais.md`, il reste à finir au
lot 1 : B4, B6, B7, A2 (point 2) et A3 à A9. Les autres essais du lot 1 semblent faits, sans résultat noté.

| Critère | État du code | Où | Essai |
|---|---|---|---|
| Vidéo de plus de 1 Go copiée et vérifiée, sans découpage | Fait et testé | `core:copy` ; `CopyEngineTest` | B1, S1 |
| Carte débranchée puis rebranchée : reprise, aucun fichier vide ou corrompu | Fait et testé | `BackupRunnerTest`, « carte debranchee puis rebranchee... » | S4, B7 |
| Même carte relancée : « Rien de nouveau » | Fait et testé | `BackupRunnerTest`, « meme carte relancee... » | S2 |
| Carte identique avant et après | Fait et testé | `core:storage` (lecture seule) | S9, B10 |
| Fichiers déjà sur le SSD inchangés | Fait et testé | `SsdStoreTest`, `BackupRunnerTest` | S10, B9 |
| Index de l'appli web relu sans erreur | Fait et testé | `IndexJsonTest`, « fichier identique a celui de l'appli web » | S7 |
| Connexion ESAM qui tient plus de 7 jours | Fait, sans test | `app:drive/GoogleAuth.kt` | A1, A8 |
| Nouvelle intervention dans « 2026 » sans quitter l'appli | Fait et testé | `DriveClientTest` | E2 |
| Sous-dossier `Jour3` dans une intervention existante, puis envoi | Partiel : seulement si l'intervention a été créée par l'appli | `app:send/DestinationScreen.kt` | E2 |
| 40 Go écran éteint, sans intervention | Fait, sans test | `app:send/SendJobService.kt` | E3 |
| Mode avion 5 minutes : reprise seule | Fait et testé | `DriveUploadTest` | E4, A4 |
| SSD débranché en plein fichier puis rebranché | Fait et testé | `QueueRunnerTest`, « SSD debranche... » | E5, A5 |
| Téléphone redémarré : file intacte | Fait et testé (relecture de la file) | `AppSmokeTest` | E6, A6 |
| Même dossier relancé : aucun doublon | Fait et testé. Limite : un fichier que Drive a reçu sans jamais le confirmer (en échec) peut être renvoyé en double par un autre fichier de même contenu et de nom différent ; un fichier retiré de la file puis remis pendant que Drive finit de l'enregistrer peut y être deux fois (`A.MP4` et `A_2.MP4`, contenu bon) ; aucun bilan n'en est faussé | `QueueRunnerTest`, `RelectureTest` | E7 |
| Échec temporaire réessayé seul | Fait et testé | `QueueRunnerTest`, `DriveUploadTest` | aucun essai prévu (E4 en partie) |
| Fichier en échec relancé en un appui | Fait et testé (logique) | `app:send`, `QueueRunnerTest` | aucun essai prévu |
| Dossier avec sous-dossiers, en un choix, identique sur Drive | Fait et testé | `SendPlanTest`, `QueueRunnerTest` | E1 |
| Pourcentage, nombre et volume exacts, même après coupure ou redémarrage | Fait et testé (calcul), écran à voir | `core:queue`, `QueueRunnerTest` | E9 |
| Objectifs de vitesse atteints, mesures à l'appui | Absent : aucune mesure | à mesurer | E10, A9, P2 |
| Vitesse et courbe affichées, complètes même écran éteint | Fait, sans test écran éteint : affichées pendant le travail, puis dans l'historique | `app:ui/SpeedChart.kt`, `app:ui/HistoryScreen.kt` | lot 5 H2 |
| Une seule saisie, plus aucune action jusqu'au bilan | Partiel : voir 5.8 | `app:backup`, `app:send` | T1, P1 |

## Hors tableaux

La section 5.9 (voir les fichiers et leurs copies), ajoutée le 29 décembre, et la section 3.3 (lire les anciens
fichiers découpés) n'étaient pas dans la demande : elles ne sont pas évaluées ligne par ligne ici. Essais F1 à F8. Noms « Carte, Disque
dur, Cloud » et signe neutre avant la première copie (décisions de Julok du 30 décembre 2026) : écrits et testés, essai R22.

## Risques connus et soupçons non prouvés

Aucun n'a été observé sur un téléphone ; aucun n'y a été cherché.

| Risque | Conséquence | Parade ou décision |
|---|---|---|
| Un fichier supprimé ou modifié directement dans Google Drive n'est pas détecté par le bilan de la carte | « La carte peut être formatée dans l'appareil » alors que la copie Drive a disparu | L'onglet Fichiers le montre (voyant Cloud rouge). Ne pas toucher au dossier Drive avant d'avoir formaté |
| Corbeille depuis l'appli, avec un autre SSD que celui de la carte, quand le téléphone ne se souvient plus de l'envoi | La fiche de l'autre SSD n'est corrigée qu'à son retour ; si l'appli a été réinstallée entre-temps, la carte peut s'afficher à tort en deux copies | Brancher le SSD qui a servi pour la carte ; ne pas réinstaller |
| Android peut rendre une liste vide, sans erreur, pour un sous-dossier illisible de la carte | Des fichiers ignorés sans le dire | L'analyse affiche le nombre et le volume lus : à comparer avec l'appareil |
| Même carte (ou deux cartes de même nom confondues), même chemin, même taille, date identique à la milliseconde, autre contenu | Non détecté : le fichier serait ignoré | Aucune |
| Même contenu sous deux noms et coupure avant l'index | Deux exemplaires sur le SSD, rien de perdu | Aucune |
| Fichier sans date sur la carte | La carte n'est jamais dite formatable | Voulu |
| Relecture unique des cartes après la mise à jour | Longue sur une carte pleine, durée non mesurée ; « Ne pas formater » jusque-là | La faire à la maison (fiche P20 bis) |
| File d'envoi fermée : un échec « différent de la carte » pas encore reporté sur le SSD n'est pas lisible | Ce fichier peut compter comme sauvegardé jusqu'à la réouverture ; jamais de feu vert pour formater | Libérer de la place, puis analyser de nouveau |
| Téléphone plein au point de ne plus écrire les réglages, puis appli tuée pendant la copie | « Reprendre la sauvegarde » peut manquer (lu dans le code, pas essayé) | Analyser de nouveau |
| File d'envoi fermée : l'onglet Fichiers, côté Drive, affiche « Lecture impossible » ; l'écran de copie dans cet état n'a pas été vu en image | Confort | Fiche R16 |
| La preuve de relecture accepte 99 % d'octets lus sur le disque | Une petite part peut venir de la mémoire du téléphone | À observer (fiche R1) |
| Vidéo découpée sans index dont le dernier morceau manque, les autres de même taille | Indétectable | Cas de l'ancienne appli web seulement |
| Android n'annonce pas le retrait d'une carte vite remplacée | L'ancien bilan peut rester jusqu'à 60 secondes | Fiche P19 bis |
| Fichiers mis en file avant la version 0.8.0 | Pas de contrôle contre la carte pour eux | Finir ou vider la file avant d'installer |
| L'attente avant relance par Android double, jusqu'à 5 h | Envoi qui tarde après des coupures | À mesurer (fiche P10) |
| Après un arrêt brutal, pourcentage trop bas un moment | Confort | Aucune |
| Accès au SSD retiré par Android : le message dit « SSD débranché » | Message trompeur | Choisir de nouveau le SSD |
| Les réponses réelles de Drive (délai de l'empreinte, reprise, refus de renommage, Drive partagé) ne sont pas vérifiées : documentation non joignable pendant la nuit | Codes d'erreur, renommage et délais reposent sur le code existant | Essais sur le vrai Drive |
| Fiches des cartes abîmées dans leurs deux exemplaires | Signalé à l'écran, mais elles ne sont pas reconstruites : plus aucune carte n'atteint deux copies sur ce SSD | Décision de Julok : les reconstruire ou non. Garder toutes les cartes |
| File d'envoi qui ne s'ouvre pas : pas de rappel sur les autres onglets | Seule la notification le dit hors de l'onglet Envoi | Aucune |
| Fiches de cartes illisibles : l'accueil de l'onglet Carte n'a pas d'avertissement propre avant l'analyse | Vu seulement à l'analyse | Aucune |
| Fichier du SSD modifié à taille égale | Vu seulement quand l'envoi le relit | Aucune |
| « Wi-Fi uniquement » : renouvellement du jeton, contrôle avant de partir et choix des dossiers hors du réseau du travail | Quelques Ko en 4G ou 5G | Aucune (fiche P12 bis) |
| « Arrêter » dans la liste des applis actives d'Android | Appli tuée sans relance | Rouvrir et reprendre (fiche P15 ter) |
| Pas de règles d'extraction de données : un transfert vers un nouveau téléphone pourrait emporter les réglages sans la file | Non essayé | Fiche R14 |
| Base de la file corrompue : Android la supprimerait | File vidée sans message ; la carte reste à une copie | Non essayé |
| Fichier abîmé que Drive refuse de renommer | Il reste sous un nom normal ; l'appli le nomme (bilan et onglet Envoi) | Le supprimer soi-même dans Drive |
| Dossier d'arrivée perdu | Toute la file se bloque, même les envois vers un autre dossier | « Choisir un autre dossier » garde la liste. Si l'ancien est à la corbeille ou introuvable, l'écran dit combien de fichiers y étaient arrivés, et ils ne comptent plus : la carte repasse à « Ne pas formater ». Analysez-la de nouveau pour les renvoyer. Limites : un sous-dossier d'intervention perdu seul est recréé sans avertissement dans l'envoi, seul le bilan de la carte le montre ; si l'ancien envoi finit juste au moment du changement, un exemplaire en trop peut rester dans l'ancien dossier : il ne compte pour aucune carte, et l'appli le contrôle en fin d'envoi (abîmé, il est renommé ou signalé). Si plus rien n'est à envoyer après une pause ou un arrêt, ce contrôle attend le prochain envoi, et l'onglet Envoi le dit |
| Corbeille ou suppression faite dans Google Drive | L'appli ne l'apprend qu'en regardant : envoi vers ce dossier, « Choisir un autre dossier », ouverture de son dossier dans le rangement (ce qui y manque est noté puis demandé à Google, 50 éléments à la fois ; sans réponse, aucune carte n'est dite formatable), contrôle avant de partir (dossiers des envois passés, 40 au plus en 8 secondes, mais pas un fichier jeté seul). D'ici là, la carte peut encore afficher « peut être formatée » | Passer par l'appli, ou ouvrir le dossier de l'intervention dans « Ranger dans Drive » avant de formater |
| Trois incidents à la suite : fichier reçu abîmé et appli tuée aussitôt, copie du SSD abîmée à son tour, puis carte sauvegardée de nouveau et bon contenu envoyé sous un autre nom | La fin d'envoi peut dire « tous vérifiés » alors que le fichier abîmé garde son vrai nom dans Drive. Le bon contenu est arrivé et vérifié, et aucune carte n'est verte à tort. Vu de temps en temps par les essais au hasard : le contrôle GitHub peut rougir pour cette raison | Vider la file : l'exemplaire repasse au contrôle |
| Fichier absent de son dossier, que Google refuse durablement de montrer | Il est décompté, lui seul : rouge possible à tort. Un refus sans motif connu, ou qui vaut pour toute l'appli, est traité comme une panne : aucune carte n'est dite formatable tant qu'il dure. Pareil si Google refuse un dossier d'arrivée pendant la relecture qui suit la perte d'un autre. Pour ces deux blocages, aucune issue dans l'appli s'ils durent | Renvoyer les fichiers décomptés. Pour un blocage, rétablir l'accès dans Google Drive |
| Fichiers « déjà là », envoyés par une version qui ne notait pas lequel | Un fichier de Drive introuvable que l'appli ne relie à rien décompte tous ces contenus : rouge possible à tort | Renvoyer : l'appli vérifie sans rien transférer |
| Fichier abîmé dans un dossier que Google dit introuvable | L'appli cesse de le suivre : si l'accès revient, il garde son nom sans avertissement. Pour lui, l'appli croit encore un seul « introuvable » de Google, sans redemander (`Destination.setAside`, `LooseCheck`). Il ne compte pour aucune carte | Aucune |
| Signal immédiat quand un envoi repris voit son dossier perdu (`folderSeenGone`) | Le renvoi qui suit relit aussi le dossier ; aucun essai ne couvre le cas où le fichier est abandonné à la seconde perte | Aucune |
| Dossier perdu après « Vider la file » | L'appli retient sur le téléphone où ses fichiers sont arrivés : ils sont décomptés aussi. Pas pour une file vidée avec une version d'avant `0.9.0-lot5`, ni après une réinstallation ou l'effacement des données de l'appli | Dans ces cas, vérifier dans Google Drive avant de formater |
| Dossier d'arrivée introuvable (supprimé ou accès retiré) | Ce qui y était ne compte plus, et la carte repasse à « Ne pas formater » : décision de Julok du 30 décembre 2026. Changer de compte Google peut avoir le même effet, si l'autre compte ne voit pas ces dossiers | Retrouver le dossier ou l'accès, puis renvoyer : ce qui y est encore est vérifié sans être transféré |
| Fichier retiré de la file puis remis pendant son envoi, suivi d'un arrêt | Drive peut garder le même contenu, bon, en double. Aucune carte n'est concernée. Vu de temps en temps par les essais au hasard : le contrôle GitHub peut rougir pour cette raison | Supprimer l'exemplaire en trop avec l'appli |
| Google a oublié un envoi en cours sans rien en créer | La fin d'envoi attend jusqu'à 5 minutes avant de conclure, sans dire pourquoi | Attendre |
| Envoi abandonné dont Google refuse durablement de montrer le fichier | Chaque fin d'envoi attend de nouveau 5 minutes et répète la même phrase, sans moyen de l'écarter | Aucune |
| Envoi oublié par Google, dossier à la corbeille et fichier reçu abîmé, les trois à la fois | La fin d'envoi peut dire « tous vérifiés » alors que ce fichier abîmé garde son vrai nom dans la corbeille ; il reviendrait avec le dossier. Le bon est renvoyé et vérifié ailleurs, et aucune carte n'est verte à tort | Ne pas sortir ce dossier de la corbeille |
| Écrans jamais vus sur le téléphone : la mise en page est vérifiée sur des images de test, pas sur un S24 Ultra, ni avec TalkBack | Texte coupé ou bouton sous le bord possibles | Fiches P22 à P24 et R9 |
