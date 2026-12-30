# Sauvegarde et envoi des rushs ESAM : cahier des charges

Une seule appli Android native pour deux étapes qui se suivent :

1. **Sauvegarder** : copier la carte SD sur le SSD et vérifier chaque copie.
2. **Envoyer** : envoyer les fichiers du SSD vers le Drive de l'ESAM, sans surveillance et sans fichier perdu.

Ce document fusionne deux projets : `julok35/esam-backup` (sauvegarde de la carte vers le SSD, appli web non terminée) et l'appli d'envoi vers Google Drive.

Nom de travail : **ESAM Sauvegarde**, identifiant `fr.julok.esamsauvegarde`. À fixer avant de configurer Google Cloud, car l'autorisation Google est liée à cet identifiant.

## 1. Problème à résoudre

- La copie de la carte SD vers le SSD se fait à la main, sans vérification.
- Dans l'appli Google Drive, naviguer, créer des dossiers et déplacer des fichiers est laborieux sur un téléphone.
- Quand un envoi échoue, Google Drive affiche seulement « Échec de l'importation », sans cause ni bouton pour relancer. Il faut retrouver le fichier soi-même, puis le renvoyer.
- Google Drive n'affiche aucune progression totale : ni pourcentage global, ni nombre de fichiers déjà envoyés.
- Dans l'appli Google Drive, Julok ne peut pas importer un dossier complet : il doit sélectionner tous les fichiers un par un.
- L'envoi se fait souvent pendant un trajet en voiture, donc sans pouvoir toucher au téléphone.

**Objectif :** saisir l'intervention une seule fois à l'arrêt, ne plus toucher au téléphone, et trouver à l'arrivée un bilan fiable.

## 2. Contexte

| Élément | Valeur |
|---|---|
| Téléphone | Samsung Galaxy S24 Ultra |
| Branchement | Hub USB-C avec lecteur de carte, SSD et port de recharge |
| Source | Carte SD ou microSD (drone, caméras) |
| SSD | exFAT, déjà lu et écrit par le téléphone |
| Fichiers | MP4, JPG, DNG, photos thermiques R-JPEG, plus les fichiers annexes DJI (SRT, LRF) |
| Noms DJI | Un vol donne plusieurs vidéos, une par caméra : `DJI_AAAAMMJJHHMMSS_NNNN_X.MP4`, X = W (grand angle), Z (zoom), T (thermique), S (écran), chacune avec son `.SRT` |
| Volume | Plusieurs dizaines de Go par intervention, avec des fichiers de plusieurs Go |
| Réseau | Souvent en 5G, en voiture |
| Destination finale | Drive partagé de l'ESAM où sont stockées les photos (gérer aussi le cas d'un simple dossier partagé) |

**Rangement, le même nom d'intervention des deux côtés :**

```text
SSD                                         Drive partagé de l'ESAM
ESAM/01 - Secours/                          ... répertoires et sous-répertoires
  2026/                                       2026/
    2026-10-18 Dolly et Max - Mont Granier/     2026-10-18 Dolly et Max - Mont Granier/
      Drone M30T/                                 sous-dossiers libres, créés à la main
                                                  (exemples : Jour1, Jour2, Rushs drone)
```

- Le rangement du SSD est celui déjà défini dans `esam-backup`, avec en plus des sous-dossiers libres si Julok en crée.
- Intervention sur plusieurs jours : un seul dossier, daté du **premier jour**, avec des sous-dossiers comme `Jour1`, `Jour2`, `Jour3` que Julok crée lui-même.
- Sur le Drive, le dossier d'intervention existe parfois déjà, mais c'est souvent à Julok de le créer.

**Utilisateurs :** Julok seul pour la V1. Si l'appli est pratique, d'autres bénévoles de l'ESAM pourront s'en servir ensuite. Prévoir cette ouverture sans la développer maintenant :

- rien de propre à Julok en dur dans le code : ni compte, ni identifiant de dossier, ni nom de dossier ;
- tous ces choix se font au premier lancement et restent modifiables dans les réglages ;
- textes de l'appli compréhensibles sans explication.

## 3. Ce que devient `esam-backup`

### 3.1 Pourquoi passer du web au natif

- L'essai du 3 novembre sur le S24 Ultra a échoué à écrire un fichier de 1 Go sur le SSD depuis Chrome. La version web contourne ce problème en découpant les vidéos, mais ce contournement n'a jamais été essayé sur le téléphone.
- Chrome ne sait pas renommer un dossier du SSD sur ce téléphone, et redemande l'accès à chaque ouverture.
- La sauvegarde écran éteint est notée comme impossible en web, et l'envoi de plusieurs heures aussi.

### 3.2 Ce qu'on garde

| Élément existant | Usage dans l'appli native |
|---|---|
| Règles de nommage (`src/core/naming.ts`) | À réécrire en Kotlin, avec les mêmes cas de test |
| Index des empreintes (`src/core/media-index.ts`) | Même fichier `ESAM/_systeme/index-empreintes.json`, même format version 1 : un SSD déjà rempli reste reconnu |
| Reconnaissance des cartes (`src/core/card.ts`) | À réécrire en Kotlin, avec les mêmes cas de test |
| Règle « aucune écriture sur une carte source » | Conservée telle quelle |
| Essais manuels (`docs/`) | Base des essais de l'appli native |

### 3.3 Ce qu'on abandonne

- Le découpage des vidéos en morceaux `.001`, `.002` : l'appli native écrit des fichiers entiers. Si le SSD contient déjà des fichiers découpés, elle doit savoir les lire et les envoyer comme un seul fichier.
- La page de test et le contournement des limites de Chrome.

### 3.4 Où mettre le code

Dans le dépôt `esam-backup`, dossier `android/`. L'appli web reste en place, sans évolution, jusqu'à ce que l'appli native ait réussi le lot 3. Mettre à jour `CLAUDE.md`, qui classe aujourd'hui l'envoi vers Drive et l'arrière-plan hors périmètre.

## 4. Parcours principal

1. Je branche le hub avec la carte et le SSD, et j'ouvre l'appli.
2. L'appli analyse la carte : nombre de fichiers, volume, fichiers déjà sauvegardés.
3. Je saisis l'intervention **une seule fois** : date préremplie, animal, commune. Ou je choisis une intervention existante.
4. Je choisis ce que je veux faire :
   - **Sauvegarder et envoyer** (proposé d'office), avec en option l'envoi de chaque fichier dès qu'il est copié et vérifié, sans attendre la fin de la carte ;
   - **Sauvegarder seulement**, par exemple sans réseau ;
   - **Envoyer seulement**, pour des fichiers déjà sur le SSD, y compris copiés à la main.
5. J'appuie sur **Démarrer** et je verrouille le téléphone.
6. Une notification m'indique quand la carte est copiée et vérifiée : je peux la retirer, à l'arrêt.
7. À l'arrivée, le bilan : « 84 fichiers sauvegardés et vérifiés, 84 envoyés et vérifiés, 0 échec ».

## 5. Fonctions de la V1

### 5.1 Intervention

- Format du nom, validé par Julok : `AAAA-MM-JJ Animal - Commune`, par exemple `2026-10-18 Dolly et Max - Mont Granier`. Un espace après la date, puis espace, tiret, espace entre l'animal et la commune.
- Date préremplie d'après la date de prise de vue la plus fréquente, modifiable. Aperçu du nom complet avant création.
- Avant de créer, proposer les interventions récentes, en premier celles de la même date ou des trois jours précédents (règle déjà écrite dans `esam-backup`).
- **Création de dossiers à la main :** un bouton « Nouveau dossier » toujours visible au moment de choisir la destination. Il crée un sous-dossier au nom libre, à n'importe quel niveau de l'intervention, puis le sélectionne. Exemples : `Jour3`, `Rushs drone`.
- L'appli ne crée et ne propose **aucun** sous-dossier par jour d'elle-même : décision de Julok.
- Le même nom sert sur le SSD et sur le Drive.

### 5.2 Sauvegarde de la carte vers le SSD

- Fonctionne sans réseau.
- Empreinte SHA-256 calculée pendant la copie, puis fichier relu sur le SSD pour comparer.
- « Sauvegarde terminée » seulement si aucun fichier n'est en échec, illisible ou oublié.
- Fichier déjà sauvegardé : non recopié, après contrôle qu'il est toujours sur le SSD.
- Même nom mais contenu différent : suffixe `_2`, `_3`. Aucun écrasement possible.
- Carte ou SSD débranché : message clair, puis reprise sans recopier les fichiers terminés.
- Refuser une carte choisie à la place du SSD, et l'inverse.
- Choix des fichiers par lesquels commencer : les plus récents ou les plus anciens, vidéos ou photos, et caméra du drone (écran, thermique, zoom, grand angle). C'est une priorité : le reste de la carte est toujours copié ensuite.

### 5.3 Envoi vers Drive

**Choisir quoi envoyer**

- **Dossier complet en un seul choix**, avec tous ses sous-dossiers. Aucune sélection fichier par fichier.
- Deux possibilités : recréer le dossier sur le Drive avec le même nom (proposé d'office), ou envoyer seulement son contenu dans le dossier de destination. L'arborescence des sous-dossiers est conservée dans les deux cas.
- Plusieurs dossiers à la fois, et possibilité de décocher des fichiers.
- Sélection de fichiers isolés possible aussi, avec « Tout sélectionner ».
- Avant de démarrer, afficher le nombre de fichiers et le volume total.

**Suivre l'envoi**

- **Barre de progression totale**, toujours visible en haut de l'écran et dans la notification : pourcentage calculé sur le volume, et non sur le nombre de fichiers.
- À côté : fichiers terminés sur le total, volume envoyé sur le total, débit, temps restant, nombre d'échecs. Exemple : « 62 % - 31 fichiers sur 84 - 24 Go sur 39 Go - 1 échec ».
- Progression de chaque fichier en dessous, les échecs regroupés en premier.
- La copie de la carte vers le SSD a sa propre barre, avec les mêmes informations.

**Reprendre après un échec**

- **L'appli réessaie d'elle-même** chaque fichier en échec, sans action de Julok, avec un délai croissant. Elle refait aussi un passage sur tous les échecs à la fin de la file.
- Si l'échec demande une action (Drive plein, accès refusé, SSD débranché), elle le dit clairement au lieu de réessayer sans fin.
- **Bouton « Relancer » sur chaque fichier en échec**, et un bouton unique « Relancer tous les échecs ». Aucun fichier à rechercher ni à resélectionner.
- La relance repart du dernier octet confirmé par Drive quand c'est possible.

**File d'attente**

- File enregistrée en base locale : elle survit à la fermeture de l'appli et au redémarrage du téléphone.
- États : en attente, en cours, en pause, vérification, terminé, échec.
- Actions : pause, reprise, annulation, relance.
- Coupure réseau : reprise automatique au dernier octet confirmé par Drive.
- SSD débranché : pause et notification, puis reprise au rebranchement, automatique si Android le permet, sinon en un appui.
- Un fichier en échec ne bloque jamais les suivants.
- Chaque échec affiche une cause en français simple : « SSD débranché », « Drive plein », « Accès refusé au dossier ».

### 5.4 Vérification de bout en bout

- L'empreinte calculée à la copie de la carte est comparée à celle que Drive renvoie (`sha256Checksum`). Un fichier n'est « envoyé » que si elles sont identiques.
- Pour chaque carte, l'appli affiche le nombre de copies vérifiées : aucune, une (SSD), ou deux (SSD et Drive).
- Tant qu'il n'y a pas deux copies vérifiées : « Ne pas formater ». L'appli ne formate jamais elle-même.
- Relancer un dossier déjà envoyé n'envoie que les nouveaux fichiers.
- Vol incomplet : si une caméra ou un `.SRT` présent sur la carte manque à l'arrivée, le bilan le nomme.
- Limite : sur le Drive, l'appli ne reconnaît que ses propres envois. Un rush déjà envoyé avec l'appli Google Drive n'est pas détecté comme doublon.

### 5.5 Rangement dans Drive

L'appli ne voit pas tout le Drive : seulement ce qu'elle a créé ou envoyé, et ce que Julok lui a désigné (voir section 8).

- Dossier de l'année : désigné une seule fois par an dans le sélecteur de Google, puis proposé d'office.
- Intervention déjà créée par un autre bénévole : choisie une première fois dans le sélecteur de Google, puis gardée en favori.
- Bouton « Nouveau dossier » (voir 5.1), utilisable aussi en dehors d'un envoi.
- Un sous-dossier créé à la main dans Google Drive doit être désigné une fois dans le sélecteur de Google. Un sous-dossier créé dans l'appli est visible tout de suite.
- Navigation et recherche parmi les dossiers et fichiers accessibles à l'appli, favoris et récents.
- Renommage, sélection multiple et déplacement des fichiers envoyés par l'appli.
- Bouton « Ouvrir dans Google Drive » pour tout le reste, dont le rangement d'anciens fichiers.
- Suppression : corbeille Drive uniquement, avec confirmation, et seulement pour les fichiers envoyés par l'appli. Un fichier mis à la corbeille ne compte plus comme copie : la carte repasse à « Ne pas formater ».
- Dossier d'arrivée vu à la corbeille de Drive : ce qui y était arrivé ne compte plus, et la carte repasse à « Ne pas formater » jusqu'à un nouvel envoi vérifié. Décision de Julok du 30 décembre 2026, relayée par la session d'orchestration : « Oui repasse à « Ne pas formater » ». Elle portait d'abord sur la corbeille seule.
- Dossier d'arrivée ou fichier arrivé **introuvable** dans Drive (supprimé, ou accès retiré) : même règle. Décision de Julok du 30 décembre 2026, tapée dans la session d'orchestration : « Oui, repasse aussi à « Ne pas formater » si introuvable ». Seulement quand Google répond que l'élément n'existe pas : une coupure, une panne, un jeton ou un droit refusé ne changent pas le bilan. Un dossier fermé en écriture non plus.
- Doute sur ce qui est perdu : **rouge**. Un fichier de Drive perdu que l'appli ne relie à rien décompte tous les contenus notés « déjà là » sans fichier connu (files des versions 0.7 et 0.8). Un dossier perdu fait relire dans Drive les autres dossiers d'arrivée ; sans réponse, aucune carte n'est dite formatable. De même pour un fichier que son dossier ne montre plus, tant que Google n'a pas dit ce qu'il est devenu. Retour au vert : relecture réussie, ou nouvel envoi vérifié pour ce qui est décompté. Proposé par la session d'orchestration, confirmé par Julok le 30 décembre 2026 : « Ok pour ton choix, doute donc rouge ».
- Fichier absent de son dossier, lu en entier, et dont Google refuse durablement de répondre (ni panne, ni limite de débit, ni refus de toute l'appli) : lui seul est décompté, jusqu'à un nouvel envoi vérifié. Sinon, un seul refus empêcherait de se prononcer sur toutes les cartes. La règle du dossier d'arrivée ne change pas : seule une réponse « introuvable » compte. Choix de la session d'orchestration du 30 décembre 2026, à confirmer par Julok.

### 5.6 Vitesse de transfert

Suivie séparément pour les deux étapes : carte SD vers SSD, et SSD vers Drive.

- **Vitesse actuelle** en Mo/s, lissée sur quelques secondes pour rester lisible. Affichée à l'écran et dans la notification.
- **Courbe dans le temps**, du début du transfert jusqu'à maintenant, avec la vitesse moyenne et la vitesse maximale. Les pauses, coupures et échecs y sont visibles.
- Sur la courbe d'envoi, indiquer le réseau utilisé (Wi-Fi ou données mobiles), pour comprendre les ralentissements.
- Sur la courbe de copie, distinguer la copie de la relecture de contrôle, qui n'ont pas la même vitesse.
- **Expliquer les ralentissements :** Julok constate avec du bon matériel des vitesses qui baissent, remontent, puis rebaissent. Enregistrer sur la même frise l'état thermique du téléphone donné par Android, le type de réseau, le fichier en cours et le volume déjà écrit. Causes à départager : chauffe du téléphone, chauffe ou cache rapide du SSD plein, réseau, petits fichiers. Afficher une cause seulement si les mesures la montrent, sinon dire qu'elle n'est pas connue.
- **Historique :** chaque transfert terminé garde sa courbe, sa durée, son volume et sa vitesse moyenne, pour comparer les cartes, les lecteurs et les réseaux.
- Le temps restant est calculé à partir de la vitesse récente.
- Ces mesures restent sur le téléphone. Aucune position GPS n'est enregistrée. Leur enregistrement ne doit pas ralentir le transfert (une mesure par seconde au plus, regroupées ensuite).

### 5.7 Réseau et batterie

- Choix par envoi : Wi-Fi uniquement, ou Wi-Fi et données mobiles.
- Pas de plafond de données mobiles dans l'appli : le téléphone s'en charge déjà. Décision de Julok.
- Alerte si la batterie est faible et que le hub n'est pas alimenté.

### 5.8 Usage en voiture

- Aucune action nécessaire après le lancement, qui se fait à l'arrêt.
- Aucune fenêtre bloquante pendant la copie et l'envoi.
- Notification sonore seulement à la fin d'une étape ou si une action est indispensable.

### 5.9 Voir les fichiers et leurs copies

Demande de Julok du 29 décembre 2026.

- Trois supports, nommés partout de la même façon, suivis du nom de celui qui est choisi : **Carte**
  (« Carte SD Julien »), **Disque dur** (« SSD Julien »), **Cloud** (« Google Drive »). Décision de Julok du
  30 décembre 2026. Les messages et les boutons gardent « SSD » et « Drive ».
- Contenu de chacun consultable, dossier par dossier.
- Pour chaque fichier, quel que soit le support regardé, trois voyants Carte, Disque (dur) et Cloud : vert, présent et conforme ;
  rouge, absent alors qu'il devrait y être ; orange clignotant lent, transfert en cours ; orange et vert en alternance, contrôle en cours.
- Signe neutre « pas encore copié » (trois points, gris) avant la première copie ou le premier envoi : rien n'attendait
  encore le fichier sur ce support. Jamais vert. Au moindre doute, la croix rouge reste. Décision de Julok du
  30 décembre 2026.
  Décision de Julok du 30 décembre 2026 (« garde le rouge ») : sur une carte déjà sauvegardée puis réutilisée sans
  formatage, les nouveaux fichiers restent en rouge jusqu'à leur copie.
- Ajoutés pour ne jamais affirmer sans preuve : orange fixe, présent mais jamais contrôlé ; gris, support non lu.

## 6. Règles de sécurité des données

- **Carte SD : lecture seule, sans exception.** Aucun fichier créé, modifié ou supprimé dessus.
- **SSD : ajout seulement.** L'appli crée de nouveaux fichiers et dossiers. Elle n'écrase, ne renomme et ne supprime aucun fichier déjà présent. Deux exceptions : son propre index dans `ESAM/_systeme/`, et une copie incomplète qu'elle vient elle-même de créer.
- **Drive :** aucune suppression définitive.
- Aucun serveur intermédiaire : les fichiers vont directement du téléphone à Google.
- Le dépôt `esam-backup` est **public** : aucun jeton, clé de signature, nom de compte ou identifiant de dossier Drive dedans, ni dans les journaux.

## 7. Choix techniques

- **Kotlin, Jetpack Compose, Material 3.** `minSdk 34`.
- **Accès à la carte et au SSD :** Storage Access Framework (`ACTION_OPEN_DOCUMENT_TREE`) avec permission persistante. Lecture et écriture en flux, sans passer par la mémoire du téléphone.
  - Pour la carte, ne conserver que la permission de lecture, et passer par une interface qui n'a aucune méthode d'écriture.
- **Copie en arrière-plan :** service de premier plan de type `dataSync`. La limite d'Android 15 (6 h par 24 h) suffit pour une copie locale.
- **Envoi en arrière-plan :** *User-Initiated Data Transfer* (`JobScheduler`, `setUserInitiated(true)`), prévu pour les longs transferts.
  - Ne pas bâtir l'envoi sur `dataSync`, à cause de la même limite de 6 h.
  - Le job doit être créé quand l'appli est visible. Pour « Sauvegarder et envoyer », vérifier au lot 4 comment enchaîner l'envoi alors que le téléphone est déjà verrouillé.
  - Le système peut l'interrompre : l'état est donc enregistré régulièrement pendant le transfert.
- **Envoi :** API Drive v3, `uploadType=resumable`, via OkHttp.
  - Envoyer chaque fichier en **une seule requête en flux** : Google indique que c'est le plus rapide. La progression se mesure sur les octets lus. Après une coupure, reprendre à l'octet confirmé par Drive.
  - Repli si le réseau coupe trop souvent : gros blocs, multiples de 256 Kio.
  - Enregistrer l'URI de session et l'octet confirmé. Avant toute reprise, demander à Drive où il en est.
  - Une session expire au bout d'une semaine : dans ce cas, recommencer ce fichier seulement.
  - Plusieurs envois simultanés, nombre ajusté selon les mesures (voir 7.1).
- **Drive partagé :** `supportsAllDrives=true` sur tous les appels, `includeItemsFromAllDrives=true` sur les listes.
- **Base locale :** Room. **Réglages :** DataStore.
- **Build :** GitHub Actions, puis tests internes Google Play. Ne pas casser la publication actuelle de l'appli web.
- **Conventions du dépôt :** interface et documentation en français, jamais de tiret cadratin ni demi-cadratin (contrôlé en CI).

### 7.1 Vitesse : la plus haute possible, sans rien céder sur la vérification

**Principe :** mesurer d'abord, optimiser ensuite. La limite doit être le matériel ou le réseau, jamais l'appli. Aucune optimisation ne supprime un contrôle d'empreinte.

**Carte SD vers SSD**

- Lire, calculer l'empreinte et écrire en parallèle, avec de gros tampons (plusieurs Mio, taille choisie par la mesure).
- Accéder directement aux fichiers par leur descripteur (`openFileDescriptor`), sans copie intermédiaire sur le téléphone.
- Utiliser le SHA-256 accéléré par le processeur.
- Relire un fichier déjà copié sur le SSD pendant que le suivant se copie, si la mesure confirme un gain.
- S'assurer que la relecture de contrôle vient bien du SSD, et non de la mémoire du téléphone : sinon elle est rapide mais ne prouve rien.
- Parcourir la carte une seule fois et garder la liste : l'accès aux dossiers par Android est lent.

**SSD vers Drive**

- Envoyer plusieurs fichiers en parallèle, et ajuster leur nombre pendant le transfert : en ajouter tant que la vitesse totale augmente, en retirer sinon.
- Comparer une connexion partagée (HTTP/2) et des connexions séparées (HTTP/1.1), et garder la plus rapide.
- Envoyer les petits fichiers (`.SRT`, photos) à côté des grosses vidéos, pour ne pas laisser de temps mort.
- Ralentir proprement si Google le demande (erreurs 403 et 429), puis réaccélérer.

**Les deux en même temps**

- Mesurer si l'envoi ralentit la copie, car la carte et le SSD partagent le hub. Si c'est le cas, donner la priorité à la copie.
- Surveiller la température du téléphone, qui peut réduire la vitesse.

**Objectifs, à mesurer sur le S24 Ultra avec le même matériel**

- Copie : au moins 80 % de la vitesse de lecture brute de la carte, relecture non comprise.
- Envoi : au moins aussi rapide que l'appli Google Drive, au même endroit et sur le même réseau.
- Noter les mesures dans `docs/`, et les refaire à chaque lot pour repérer un ralentissement.

**Aide au diagnostic :** si la copie est anormalement lente, l'appli le signale et conseille de vérifier le câble, le hub, le lecteur et la carte. Un seul élément en USB 2.0 suffit à tout ralentir.

## 8. Autorisation Google : sans passer par l'administrateur

**Décision :** le projet Google Cloud est créé sur le **compte Google personnel** de Julok. Dans l'appli, Julok se connecte avec son **compte ESAM**, comme avec n'importe quelle appli tierce.

| Réglage | Valeur |
|---|---|
| Propriétaire du projet Google Cloud | Compte personnel de Julok |
| Type d'utilisateurs | **External** |
| État de publication | **In production** (pas Testing, où l'autorisation expire au bout de 7 jours) |
| Accès demandé | **`drive.file` uniquement**, classé non sensible par Google |
| API à activer | Google Drive API et Google Picker API |
| Compte utilisé dans l'appli | Compte ESAM |

**Ne jamais demander l'accès complet `drive`.** Google le classe comme restreint : il impose une procédure de validation lourde pour une appli publiée. Si une fonction semble en avoir besoin, s'arrêter et poser la question à Julok.

**Ce que `drive.file` permet :** créer des dossiers et des fichiers, gérer ceux que l'appli a créés, et accéder aux éléments que Julok désigne dans le sélecteur de Google (Google Picker). Sur Android, la sélection d'un dossier s'active avec `PICKER_ALLOW_FOLDER_SELECTION`.

**Ce qu'il ne permet pas :** parcourir librement le Drive de l'ESAM, ni ranger d'anciens fichiers que l'appli n'a pas envoyés.

**À vérifier dès le lot 1, car la documentation de Google ne le précise pas :**

1. Le dossier « 2026 », une fois désigné dans le sélecteur, accepte bien la création d'un dossier d'intervention, d'un sous-dossier et les envois.
2. Cela marche dans le Drive partagé de l'ESAM. **C'est le point décisif pour l'envoi.**
3. L'autorisation tient plus de 7 jours.
4. Le jeton d'accès se renouvelle seul, écran éteint, pendant un envoi de plusieurs heures.

**Blocage possible :** l'organisation ESAM peut interdire les applis tierces. Cela se voit dès la première connexion. Dans ce cas seulement, demander à l'administrateur Google de l'ESAM d'autoriser l'appli.

L'appli doit détecter une autorisation expirée ou retirée **avant** de lancer un envoi.

## 9. Hors périmètre de la V1

Montage ou compression vidéo (rôle de `esam-rush`), formatage des cartes, réception des médias des autres téléphones, iPhone, Android Auto, synchronisation dans les deux sens, gestion de plusieurs utilisateurs.

**À étudier avant d'ouvrir l'appli à d'autres bénévoles :**

- chacun se connecte avec son propre compte ESAM et désigne lui-même le dossier de l'année ;
- vérifier si l'appli d'un bénévole voit les dossiers et fichiers créés par celle d'un autre. Sinon, deux personnes peuvent créer la même intervention ou envoyer le même rush en double ;
- l'appli demande Android 14 au minimum : vérifier les téléphones des bénévoles.

## 10. Lots de réalisation

Chaque lot se termine par un essai sur le vrai téléphone avant de passer au suivant.

1. **Preuve de faisabilité, deux essais indépendants.**
   - **Essai A, Drive :** connexion avec le compte ESAM, choix du dossier « 2026 » du Drive partagé, création d'une intervention de test, envoi avec reprise d'un fichier de plus de 5 Go depuis le SSD, écran éteint. Vérifier les quatre points de la section 8.
   - **Essai B, SSD :** copie d'une vidéo de plus de 1 Go de la carte vers le SSD, en un seul fichier, écran éteint, avec vérification de l'empreinte. C'est ce qui a échoué avec Chrome.
   - Pour les deux essais, noter la vitesse obtenue et la comparer aux objectifs de la section 7.1.
2. **Envoyer.** Dossier complet du SSD avec ses sous-dossiers, file d'attente, progression totale, relance automatique et manuelle des échecs, vitesse actuelle et courbe, vérification, doublons, création de l'intervention sur le Drive.
3. **Sauvegarder.** Carte entière, index, reprise, doublons, reconnaissance des cartes, vitesse actuelle et courbe.
4. **Enchaîner.** « Sauvegarder et envoyer » en un seul lancement, bilan commun, nombre de copies vérifiées.
5. **Rangement dans Drive et finitions.** Favoris, récents, déplacement, données mobiles, batterie, historique, diffusion Google Play.

Si l'essai A échoue, l'envoi est à revoir, mais la sauvegarde peut avancer. Si l'essai B échoue, c'est l'inverse.

## 11. Critères d'acceptation

**Sauvegarde**

- [ ] Une carte avec une vidéo de plus de 1 Go est copiée et vérifiée, sans découpage.
- [ ] Carte débranchée pendant la copie, puis rebranchée : reprise, aucun fichier vide ou corrompu sur le SSD.
- [ ] Même carte relancée : « Rien de nouveau ».
- [ ] Le contenu de la carte est strictement identique avant et après.
- [ ] Les fichiers déjà présents sur le SSD sont inchangés.
- [ ] L'index créé par l'appli web est relu sans erreur.

**Envoi**

- [ ] La connexion avec le compte ESAM fonctionne, et tient plus de 7 jours sans se reconnecter.
- [ ] Une nouvelle intervention se crée dans « 2026 » sans quitter l'appli.
- [ ] Un sous-dossier au nom libre, par exemple `Jour3`, se crée dans une intervention existante, puis reçoit les fichiers.
- [ ] Un envoi d'au moins 40 Go se termine écran éteint, sans intervention.
- [ ] Mode avion pendant 5 minutes : l'envoi reprend seul, sans repartir de zéro.
- [ ] SSD débranché en plein fichier puis rebranché : aucun fichier corrompu, reprise au bon endroit.
- [ ] Téléphone redémarré : la file est intacte.
- [ ] Même dossier relancé : aucun doublon.
- [ ] Un échec temporaire est réessayé par l'appli, sans aucune action.
- [ ] Un fichier resté en échec se relance en un appui, sans le rechercher.
- [ ] Un dossier avec des sous-dossiers s'envoie en un seul choix, et se retrouve à l'identique sur le Drive.
- [ ] Le pourcentage total, le nombre de fichiers et le volume sont exacts pendant l'envoi, y compris après une coupure ou un redémarrage.

**Les deux ensemble**

- [ ] Les objectifs de vitesse de la section 7.1 sont atteints, mesures à l'appui.
- [ ] La vitesse actuelle et sa courbe s'affichent pour la copie et pour l'envoi, et la courbe est complète même si l'écran est resté éteint.
- [ ] Une seule saisie de l'intervention, puis plus aucune action jusqu'au bilan.

## 12. À confirmer par Julok

Répondu par Julok le 29/12/2026 :

1. Le rangement limité aux fichiers envoyés par l'appli suffit (voir sections 5.5 et 8).
2. Pas de plafond de données mobiles : le téléphone s'en charge déjà.

## 13. Message de lancement pour Claude Code

À lancer dans le dépôt `julok35/esam-backup`.

```text
Lis CAHIER-DES-CHARGES.md en entier, puis CLAUDE.md, docs/ et src/core. Le
cahier des charges remplace CLAUDE.md là où ils se contredisent. Réalise
uniquement le lot 1 (essais A et B) dans le dossier android/, puis arrête-toi et
donne-moi la procédure d'essai sur mon Galaxy S24 Ultra.

Ne modifie pas l'appli web. Vérifie dans la documentation officielle Android et
Google Drive les API que tu utilises. Guide-moi pas à pas pour la configuration
Google Cloud : le projet se crée sur mon compte Google personnel, et je me
connecte dans l'appli avec mon compte ESAM. Utilise uniquement l'accès
drive.file. N'écris jamais sur la carte SD. Sur le SSD, n'écrase et ne supprime
aucun fichier existant. Le dépôt est public : n'y mets aucun secret.
```

## Références

- Dépôt fusionné : https://github.com/julok35/esam-backup
- Transferts lancés par l'utilisateur : https://developer.android.com/develop/background-work/background-tasks/uidt
- Types de services de premier plan : https://developer.android.com/develop/background-work/services/fgs/service-types
- Limite des services `dataSync` : https://developer.android.com/develop/background-work/services/fgs/timeout
- Envois avec reprise : https://developers.google.com/workspace/drive/api/guides/manage-uploads
- Niveaux d'accès à Drive : https://developers.google.com/workspace/drive/api/guides/api-specific-auth
- Sélecteur Google sur Android : https://developers.google.com/workspace/drive/picker/guides/desktop-mobile-picker
- Modes Testing et In production : https://support.google.com/cloud/answer/15549945
