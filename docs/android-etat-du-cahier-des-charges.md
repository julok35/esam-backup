# Appli Android : où en est-on, exigence par exigence

- **Date de la lecture :** 29 décembre 2026.
- **Version lue :** `0.7.0-fichiers` (`versionCode` 8), branche `claudeju/festive-mccarthy-jvp4rc`, commit `7c7ac06`.
- **Méthode :** lecture du code de `android/core` et `android/app` et de leurs tests. Rien n'a été compilé ni
  essayé sur un téléphone pour ce document. Des corrections étaient en cours ailleurs : elles n'y sont pas.

## Résumé

1. **Données, avant tout :** les lots 2 à 4 n'ont rien de validé sur le téléphone, le lot 1 en partie. Ne pas formater une carte sur la foi de l'appli.
2. **Données :** le bilan « deux copies » n'est gardé que pour la dernière carte, et n'est plus revérifié (un fichier supprimé ensuite dans Drive ne se voit pas sur l'écran Carte).
3. **Données :** un fichier illisible ou un envoi manqué n'est pas repris dans la phrase « vol incomplet ». Un rush envoyé une autre année irait dans le dossier d'année déjà choisi.
4. **Temps perdu :** « Sauvegarder et envoyer » ne vérifie ni l'autorisation Google ni le réseau avant de partir.
5. **Temps perdu :** il faut toucher le téléphone après un redémarrage, une appli fermée pendant la copie, ou un support absent plus de 30 minutes.
6. **Temps perdu :** pas d'alerte de batterie, pas de sous-dossier libre (`Jour3`) sur le SSD, rangement dans Drive (lot 5) pas relié aux écrans.
7. **Confort :** historique sans courbe ni durée, ralentissements non expliqués, pas de conseil « câble ou hub » si la copie est lente.
8. **Acquis (dans le code et les tests) :** carte en lecture seule, copie avec relecture, reprise sans recopie, aucun écrasement, file d'envoi durable, empreinte comparée à Drive.

## Comment lire les tableaux

- **Fait et testé** : le code le fait, et un test automatique le vérifie (avec de faux supports et un faux Drive).
- **Fait, sans test** : le code le fait, aucun test ne le vérifie directement. Cela comprend la plupart des écrans
  et des services Android.
- **Logique écrite, pas reliée aux écrans** : le calcul existe dans `android/core`, rien dans l'appli ne l'appelle.
- **Partiel** : une partie manque ; la case « Où » dit laquelle.
- **Absent** : rien dans le code.

Chemins raccourcis : `core:` = `android/core/src/main/kotlin/fr/julok/esamsauvegarde/core/`,
`app:` = `android/app/src/main/kotlin/fr/julok/esamsauvegarde/`. Les tests sont dans les dossiers `src/test` voisins.
Essais : B et A dans `docs/android-lot-1-essais.md` ; G, S, O, E, T, P et F dans
`docs/android-lots-2-3-4-essais.md`.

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
| Fonctionne sans réseau | Fait, sans test | `app:backup/BackupJob.kt` (la copie n'utilise pas le réseau) | T2 |
| SHA-256 pendant la copie, puis relecture sur le SSD | Fait et testé | `core:backup/BackupRunner.kt`, `core:copy/CopyEngine.kt` ; `BackupRunnerTest`, « carte entiere copiee, verifiee et notee dans l'index en deux exemplaires » | B1, B2, S1 |
| « Terminée » seulement sans échec, illisible ni oubli | Fait et testé | `core:backup/BackupRunner.kt` ; « fichier illisible, sauvegarde incomplete et vol nomme » | B7, S1 |
| Déjà sauvegardé : non recopié, après contrôle sur le SSD | Fait et testé (le contrôle porte sur la présence et la taille, pas sur le contenu) | `core:backup/BackupRunner.kt`, index ; « meme carte relancee, rien de nouveau et aucun fichier relu », « fichier efface du SSD, recopie malgre l'index » | S2, S3 |
| Même nom, contenu différent : suffixe, aucun écrasement | Fait et testé | « meme nom et contenu different, suffixe sans ecraser » | S10 |
| Débranchement : message clair puis reprise sans recopier | Fait et testé pour la reprise ; au-delà de 30 minutes il faut toucher « Reprendre » | `app:backup/BackupJob.kt` ; « carte debranchee puis rebranchee, reprise sans recopier et bilan complet » | S4, S5, B6, B7 |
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
| Fichiers, volume, débit, temps restant, échecs à côté | Partiel : la notification n'a pas le temps restant | `app:run/RunTexts.kt` (`progressText`), `app:ui/RunPanel.kt` | E9 |
| Progression par fichier, échecs d'abord | Fait, sans test (écran) | `app:send` | E1 |
| Barre propre à la copie carte vers SSD | Fait, sans test (écran) | `app:ui/RunPanel.kt`, `app:backup` | G5, G6 |
| Réessai automatique, délai croissant, dernier passage | Fait et testé | `core:queue/QueueRunner` ; « essais epuises, un dernier passage... » | E4 |
| Échec qui demande une action : le dire sans réessayer sans fin | Fait et testé | `core:queue` ; `QueueRunnerTest`, « Drive plein... », « SSD debranche... » | E5 |
| « Relancer » par fichier et « Relancer tous les échecs » | Fait et testé (logique), bouton global montré seulement s'il y a du travail en file | `core:queue`, `app:send` ; `QueueRunnerTest` | aucun essai prévu |
| Relance depuis le dernier octet confirmé | Fait et testé | `core:drive/ResumableUploader.kt` ; `DriveUploadTest`, « processus tue puis relance depuis l'etat enregistre » | E4, A4 |
| File en base locale, survit à la fermeture et au redémarrage | Fait et testé (relecture) ; le redémarrage réel reste à voir | `app:send/QueueDatabase.kt` ; `AppSmokeTest`, « file relue a l'identique apres fermeture » | E6, A6 |
| États : attente, cours, pause, vérification, terminé, échec | Fait et testé ; la pause vaut pour toute la file, pas par fichier | `core:queue` ; `QueueRunnerTest` | E8 |
| Actions : pause, reprise, annulation, relance | Fait, sans test pour les boutons | `app:send/SendModel.kt` | E8, P6, P7, T5 |
| Coupure réseau : reprise automatique | Fait et testé | `DriveUploadTest`, « changement de reseau reprend aussitot » ; `QueueRunnerTest`, « sans reseau, aucun fichier n'est declare en echec » | E4, A4 |
| SSD débranché : pause, notification, reprise au rebranchement | Fait et testé pour la pause ; reprise seule jusqu'à 30 minutes, puis un appui | `app:send/SendJobService.kt` ; « SSD debranche... » | E5, A5 |
| Un échec ne bloque pas les suivants | Fait et testé | `QueueRunnerTest` | aucun essai prévu |
| Cause de chaque échec en français simple | Fait et testé | `core:drive` (erreurs), `app:copy/CopyMessages.kt` ; `QueueRunnerTest`, `DriveUploadTest` | E5 |

## 5.4 Vérification de bout en bout

| Exigence | État | Où | Reste à prouver sur le téléphone |
|---|---|---|---|
| « Envoyé » seulement si l'empreinte de Drive est identique | Fait et testé | `core:drive/DriveUpload.kt` ; `DriveUploadTest`, « empreinte differente » | E1, A3 |
| Copies vérifiées par carte : aucune, une, deux | Partiel : une seule carte suivie à la fois ; la suivante remplace le bilan, et un envoi qui finit après n'est plus compté. Les envois de l'onglet Envoi ne comptent pas | `core:backup/CardSafety.kt`, `app:backup/BackupMemory.kt` ; `CardSafetyTest`, « deux copies seulement si tout est sauvegarde et envoye » | T1, T4, T5 |
| « Ne pas formater » tant qu'il n'y a pas deux copies ; jamais de formatage | Partiel : l'appli ne formate pas, mais l'avis ne s'affiche que pour la dernière carte et n'est pas revérifié ensuite | `app:backup/BackupMemory.kt`, écran Carte ; `CardSafetyTest` | T5, P7 |
| Relancer un dossier envoyé n'envoie que les nouveaux fichiers | Fait et testé | `QueueRunnerTest`, « relancer un dossier deja envoye n'envoie que les nouveaux fichiers » | E7 |
| Vol incomplet : nommer la caméra ou le `.SRT` manquant à l'arrivée | Partiel : nommés à la fin de la sauvegarde pour les échecs, non prouvés et restants ; pas pour les illisibles ni pour ce qui manque sur Drive | `core:backup/BackupRunner.kt`, `app:backup/BackupJob.kt` ; « fichier illisible, sauvegarde incomplete et vol nomme » | aucun essai prévu |
| Sur Drive, seuls les envois de l'appli sont reconnus (limite) | Fait, sans test : limite respectée et écrite dans les essais | `core:drive/DriveClient.kt` | F8 |

## 5.5 Rangement dans Drive

| Exigence | État | Où | Reste à prouver sur le téléphone |
|---|---|---|---|
| Dossier de l'année désigné une fois par an, puis proposé | Partiel : désigné dans le sélecteur et gardé, mais aucun rappel au changement d'année | `app:drive/DriveConnection.kt`, `app:drive/GoogleAuth.kt` ; `core:drive/YearFolder.kt` (rappel non relié) | A1 |
| Intervention d'un autre bénévole : choisie dans le sélecteur, gardée en favori | Absent | aucun sélecteur pour autre chose que le dossier de l'année | aucun essai prévu |
| « Nouveau dossier » utilisable hors d'un envoi | Absent | seulement `app:send/DestinationScreen.kt` | aucun essai prévu |
| Sous-dossier créé dans Google Drive : à désigner une fois | Absent | aucun moyen de le désigner | aucun essai prévu |
| Sous-dossier créé dans l'appli visible tout de suite | Fait, sans test sur le vrai Drive | `core:drive/DriveClient.kt` ; `DriveClientTest`, « dossier cree dans un Drive partage » | E2 |
| Navigation et recherche, favoris et récents | Partiel : navigation dans l'onglet Fichiers et au choix de destination ; ni recherche, ni favoris, ni récents | `app:files`, `app:send/DestinationScreen.kt` ; `FilesTest` | F2 |
| Renommer, sélection multiple, déplacer les fichiers envoyés | Logique écrite, pas reliée aux écrans (renommage et déplacement) ; sélection multiple absente | `core:drive/DriveOrganizer.kt` ; `DriveOrganizerTest` | aucun essai prévu |
| Bouton « Ouvrir dans Google Drive » | Logique écrite, pas reliée aux écrans (l'adresse est calculée) | `core:drive/DriveOrganizer.kt` (`webAddress`) | aucun essai prévu |
| Corbeille seulement, avec confirmation, et la carte repasse à « Ne pas formater » | Logique écrite, pas reliée aux écrans | `core:drive/DriveOrganizer.kt`, `core:backup/WithdrawnCopies.kt` ; `DriveOrganizerTest`, `WithdrawnCopiesTest` | aucun essai prévu |

## 5.6 Vitesse de transfert

| Exigence | État | Où | Reste à prouver sur le téléphone |
|---|---|---|---|
| Vitesse actuelle lissée, à l'écran et dans la notification | Fait et testé (calcul) | `core:metrics` (`SpeedTracker`), `app:run/RunTexts.kt` ; `SpeedTrackerTest` | G5 |
| Courbe depuis le début, moyenne et maximum, pauses et échecs visibles | Partiel : courbe et valeurs présentes, moyenne et maximum repliées sous « Vitesse et température » | `app:ui/SpeedChart.kt`, `app:ui/RunPanel.kt` ; `SampleHistoryTest` | aucun essai prévu |
| Réseau utilisé indiqué sur la courbe d'envoi | Fait, sans test | `app:ui/SpeedChart.kt`, `app:ui/RunPanel.kt` (file d'envoi comprise) | aucun essai prévu |
| Copie et relecture distinguées sur la courbe | Fait, sans test | `app:ui/SpeedChart.kt` | aucun essai prévu |
| Expliquer les ralentissements, sur une frise commune (température, réseau, fichier, volume) | Partiel : température et mesures enregistrées, avertissement si le téléphone chauffe ; aucune cause donnée, fichier en cours absent de la frise | `app:ui/RunPanel.kt`, `core:metrics` | P8 (chaleur seulement) |
| Historique : courbe, durée, volume, vitesse moyenne de chaque transfert | Partiel : résultat, vitesse moyenne et maximale, journal à partager ; ni courbe, ni durée affichée, ni comparaison | `app:ui/HistoryScreen.kt` ; `core:journal/RunComparison.kt` non relié, `RunComparisonTest` | aucun essai prévu |
| Temps restant calculé sur la vitesse récente | Partiel : avec plusieurs phases, il part de la moyenne depuis le début | `app:ui/RunPanel.kt`, `core:metrics/Format.kt` (`overallSpeed`) ; `FormatTest` | G6 |
| Mesures locales, sans GPS, une par seconde au plus | Fait et testé (rythme) ; aucune permission de position | `core:metrics` ; `SampleHistoryTest` | aucun essai prévu |

## 5.7 Réseau et batterie

| Exigence | État | Où | Reste à prouver sur le téléphone |
|---|---|---|---|
| Choix par envoi : Wi-Fi seul, ou avec données mobiles | Partiel : le choix existe, mais il vaut pour toute la file et non pour un envoi donné | `app:send`, `app:drive/JobNetwork.kt` | T2 (sans réseau seulement) |
| Pas de plafond de données mobiles | Fait, sans test | aucun plafond dans le code | aucun essai prévu |
| Alerte batterie faible et hub non alimenté | Logique écrite, pas reliée aux écrans | `core:metrics/BatteryWatch.kt` ; `BatteryWatchTest` | aucun essai prévu |

## 5.8 Usage en voiture

| Exigence | État | Où | Reste à prouver sur le téléphone |
|---|---|---|---|
| Aucune action après le lancement | Partiel : il en faut après un redémarrage ou une appli fermée pendant la copie (la copie ne repart pas seule), après 30 minutes sans support, ou si Google redemande l'accord | `app:backup` (service de copie `START_NOT_STICKY`), `app:send/SendJobService.kt` | T1, T3, E6 |
| Aucune fenêtre bloquante pendant copie et envoi | Fait, sans test : des confirmations seulement après un appui | `app:ui`, `app:send` | T1 |
| Son seulement en fin d'étape ou si une action est indispensable | Fait, sans test | `app:run/RunNotifications.kt` | T1, E5 |

## 6. Règles de sécurité des données

| Exigence | État | Où | Reste à prouver sur le téléphone |
|---|---|---|---|
| Carte en lecture seule, sans exception | Fait et testé | `app:copy/CopyModel.kt` (`pickCard` ne garde que la lecture), interface sans écriture dans `core:storage` ; `VolumeRulesTest` | S9, B10 |
| SSD : ajout seulement, sauf l'index et la copie incomplète de l'appli | Fait et testé | `app:copy/Ssd.kt`, `core:storage/Storage.kt` ; `SsdStoreTest`, « copie incomplete notee, effacee seule ». Le fichier des cartes est réécrit sur place, en un seul exemplaire | S10, B9 |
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
| Détecter une autorisation expirée ou retirée avant de lancer un envoi | Partiel : détectée au choix de la destination dans l'onglet Envoi ; pas avant « Sauvegarder et envoyer » | `app:send/SendModel.kt` ; absent de `app:backup/BackupModel.kt` | aucun essai prévu |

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
| Même dossier relancé : aucun doublon | Fait et testé | `QueueRunnerTest` | E7 |
| Échec temporaire réessayé seul | Fait et testé | `QueueRunnerTest`, `DriveUploadTest` | aucun essai prévu (E4 en partie) |
| Fichier en échec relancé en un appui | Fait et testé (logique) | `app:send`, `QueueRunnerTest` | aucun essai prévu |
| Dossier avec sous-dossiers, en un choix, identique sur Drive | Fait et testé | `SendPlanTest`, `QueueRunnerTest` | E1 |
| Pourcentage, nombre et volume exacts, même après coupure ou redémarrage | Fait et testé (calcul), écran à voir | `core:queue`, `QueueRunnerTest` | E9 |
| Objectifs de vitesse atteints, mesures à l'appui | Absent : aucune mesure | à mesurer | E10, A9, P2 |
| Vitesse et courbe affichées, complètes même écran éteint | Partiel : affichées pendant le travail, pas gardées dans l'historique | `app:ui/SpeedChart.kt` | aucun essai prévu |
| Une seule saisie, plus aucune action jusqu'au bilan | Partiel : voir 5.8 | `app:backup`, `app:send` | T1, P1 |

## Hors tableaux

La section 5.9 (voir les fichiers et leurs copies), ajoutée le 29 décembre, et la section 3.3 (lire les anciens
fichiers découpés) n'étaient pas dans la demande : elles ne sont pas évaluées ligne par ligne ici. Essais F1 à F8.
