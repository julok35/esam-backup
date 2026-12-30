# Appli Android, lot 1 : essais sur le Galaxy S24 Ultra

> Point d'entrée des essais : [`android-essais-telephone.md`](android-essais-telephone.md).

Deux essais indépendants, pour savoir si l'appli native est possible :

- **Essai B, SSD** : copier une grosse vidéo de la carte vers le SSD, et prouver que la copie est bonne.
  À faire en premier : **aucun réglage Google n'est nécessaire**.
- **Essai A, Drive** : envoyer un gros fichier du SSD vers le Drive de l'ESAM.

**Rien de ce qui suit n'est encore validé sur le téléphone.** Déjà vérifié sur ordinateur :

- la logique (copie, empreintes, reprise, vitesse, échanges avec un faux Drive), par des tests automatiques ;
- l'essai B dans un Android 14 émulé, avec une fausse carte et un faux SSD de 512 Mo : copie de 60 Mo écran
  éteint, contrôle après rebranchement, SSD retiré en pleine copie. Ce n'est ni un S24 Ultra, ni de l'exFAT,
  ni un fichier de plus de 1 Go.

Tout ce qui dépend du téléphone, du hub, du vrai SSD et de Google reste à vérifier ici.

## Avant de commencer

- [ ] Utiliser une carte **dont les fichiers sont déjà copiés ailleurs**. Si elle a un verrou, le mettre.
- [ ] La carte contient une vidéo de plus de 1 Go.
- [ ] Le SSD est en exFAT, avec au moins 15 Go libres.
- [ ] Le téléphone est chargé, ou le hub est alimenté.
- [ ] **Ne jamais formater la carte sur la foi de ces essais.**

## 1. Installer l'appli

1. Télécharger le fichier `ESAM-Sauvegarde-0.1.2-lot1.apk` sur le téléphone, puis l'ouvrir.
2. Android demande d'autoriser l'installation depuis cette source : accepter pour l'appli utilisée
   (Chrome, Claude, Mes fichiers), puis revenir et appuyer sur **Installer**.
3. Si Samsung bloque l'installation : Paramètres, Sécurité et confidentialité, **Blocage automatique**,
   le désactiver le temps de l'installation, puis le remettre.
4. Ouvrir **ESAM Sauvegarde** et accepter les notifications.
5. Paramètres, Applications, ESAM Sauvegarde, Batterie : choisir **Non restreint**. Samsung peut sinon
   arrêter une appli écran éteint.

Les prochaines versions s'installeront par-dessus, à condition d'être signées avec la même clé.

**À garder précieusement, hors du dépôt :** l'archive `ESAM-Sauvegarde-cle-essai.zip` (clé et mot de
passe). Sans elle, il faudrait désinstaller l'appli et refaire le réglage Google. Ne pas la partager.

## 2. Essai B : de la carte vers le SSD

### B1. Copie de plus de 1 Go, écran éteint

1. Brancher le hub, la carte et le SSD. Ouvrir **Réglages** (roue dentée), **Essais techniques**,
   **Essai B : SSD**.
2. **Choisir la carte**. Si Android refuse la carte entière, ouvrir son dossier `DCIM` et le choisir.
3. **Choisir le SSD** : le SSD lui-même. Si Android le refuse (« Impossible d'utiliser ce dossier »),
   choisir son dossier `ESAM`, ou le créer sur place. Si l'appli demande « Est-ce bien le
   SSD ? », lire les noms de dossiers affichés avant de confirmer : c'est ce qui évite d'écrire sur une
   autre carte.
4. Sélectionner une vidéo de plus de 1 Go, puis **Copier et vérifier**.
5. **Éteindre l'écran** et attendre la notification.

La copie arrive dans `ESAM/_essais/essai-B <date et heure>/`, un dossier neuf à chaque essai.

| Message final | Sens |
|---|---|
| Vert, **Essai réussi** | Fichier identique, et relu sur le SSD lui-même. Critère atteint |
| Orange, **Copie identique, preuve incomplète** | Fichier identique, mais la relecture est peut-être venue de la mémoire du téléphone. Faire l'essai B2 |
| Rouge, **Échec de l'essai** | Noter le message et partager le journal |

### B2. Contrôle après rebranchement

À faire dans tous les cas : c'est la preuve la plus solide, car la mémoire du téléphone ne peut plus
contenir le fichier.

1. **Laisser l'appli ouverte**. Éjecter le SSD depuis les notifications d'Android, puis le débrancher.
2. **Attendre** que l'écran indique « Débranchement du SSD constaté » avant de rebrancher.
3. Rebrancher, attendre quelques secondes, puis **Contrôler après rebranchement**.

### Liste des essais B

| N° | Essai | Réussite si | Résultat et date |
|---|---|---|---|
| B1 | Copie de plus de 1 Go, écran éteint | Vert, ou orange puis B2 vert. Un seul fichier, à la bonne taille | |
| B2 | Contrôle après rebranchement | Vert | |
| B3 | Ouvrir la copie avec une appli vidéo du téléphone | Elle se lit, y compris à la fin | |
| B4 | Fichier de plus de 4 Go | Vert, un seul fichier | |
| B5 | Choisir la carte quand l'appli demande le SSD | Refus, ou question. Répondre **Non** : rien n'est écrit | |
| B6 (support sans données uniques) | Débrancher le SSD pendant une copie | Jamais « réussi ». Android peut fermer l'appli : la rouvrir, elle doit signaler la copie incomplète. Un fichier `.esam-partiel` peut rester : ne pas l'utiliser | |
| B7 | Débrancher la carte pendant une copie | Message clair, jamais « réussi » | |
| B8 | **Arrêter** pendant une copie | « Essai arrêté », copie incomplète supprimée | |
| B9 | Comparer les fichiers déjà présents sur le SSD avant et après | Aucun changement en dehors de `ESAM/_essais/` | |
| B10 | Comparer la carte avant et après, sur un ordinateur | Mêmes fichiers. Android, et non l'appli, peut créer des dossiers vides (`Android`, `Alarms`, `Music`...) dès le branchement : comparer avec une carte branchée sans ouvrir l'appli | |

**Vitesse.** Noter la vitesse moyenne de copie, puis celle de relecture. L'objectif est 80 % de la vitesse
de lecture de la carte. Si la copie dure plusieurs minutes, regarder la courbe : la bande du dessous
montre la chauffe du téléphone.

**Après les essais**, partager le journal (voir la partie 5). Les dossiers de `ESAM/_essais/` peuvent être
effacés à la main : l'appli ne les efface jamais.

## 3. Réglage Google, une seule fois

Compter une demi-heure, sur un ordinateur, avec le **compte Google personnel**. Le compte ESAM ne sert
que plus tard, dans l'appli. Google renomme parfois ses menus : chercher le nom le plus proche.

### 3.1 Créer le projet

1. Ouvrir https://console.cloud.google.com et vérifier en haut à droite que c'est bien le compte personnel.
2. Accepter les conditions si Google le demande. Aucune carte bancaire n'est nécessaire.
3. En haut, sélecteur de projet, **Nouveau projet**. Nom : `ESAM Sauvegarde`. Organisation : aucune. **Créer**,
   puis sélectionner ce projet.

### 3.2 Activer les deux API

1. Menu, **API et services**, **Bibliothèque**.
2. Chercher `Google Drive API`, l'ouvrir, **Activer**.
3. Faire de même avec `Google Picker API`.

### 3.3 Décrire l'appli

1. Menu, **Google Auth Platform**, **Commencer** (Get started).
2. Nom de l'appli : `ESAM Sauvegarde`. Adresse d'assistance : l'adresse personnelle proposée.
3. Audience (cible) : **Externe** (External).
4. Coordonnées : l'adresse personnelle. Accepter les règles, puis **Créer**.

Ne pas ajouter de logo : il demanderait une vérification par Google.

### 3.4 Limiter l'accès

1. **Accès aux données** (Data Access), **Ajouter ou supprimer des niveaux d'accès**.
2. Cocher uniquement `https://www.googleapis.com/auth/drive.file`, puis **Mettre à jour** et **Enregistrer**.
3. Il doit apparaître dans les accès **non sensibles**. Si un accès sensible ou restreint est présent, le retirer.

### 3.5 Publier

1. **Audience**, **Publier l'application** (Publish app), confirmer.
2. L'état doit être **En production** (In production). En mode Test, l'autorisation tombe au bout de 7 jours,
   ce qui fausserait l'essai.

La page « Branding » peut signaler que le nom de l'appli n'est pas vérifié : l'écran de connexion peut
alors ne pas afficher ce nom. Si Google **bloque** la publication en réclamant des informations, s'arrêter
et noter le message exact.

### 3.6 Déclarer l'appli Android

1. **Clients**, **Créer un client**. Type : **Android**.
2. Nom : `ESAM Sauvegarde essai`.
3. Nom du package : `fr.julok.esamsauvegarde`
4. Empreinte SHA-1 : celle de la clé d'essai, écrite dans le fichier `LISEZ-MOI.txt` de l'archive de la clé.
5. **Créer**. Ne télécharger aucun fichier : l'appli n'en a pas besoin, et le dépôt est public.

Attendre au moins 5 minutes. Google indique que cela peut parfois prendre quelques heures.

## 4. Essai A : du SSD vers Drive

### A1. Connexion et dossier « 2026 »

1. **Réglages** (roue dentée), **Essais techniques**, **Essai A : Drive**, **Se connecter et choisir le dossier**.
2. Choisir le **compte ESAM**, accepter, puis choisir le dossier **2026** du Drive partagé.

| Ce qui s'affiche | Que faire |
|---|---|
| « Connexion refusée », ou une page Google parlant de l'administrateur | L'ESAM bloque les applis extérieures. Demander à l'administrateur Google de l'ESAM d'autoriser l'appli |
| « Google ne reconnaît pas cette appli » ou « Google n'a pas pu répondre » | Vérifier le nom du package et l'empreinte SHA-1 (3.6), attendre, réessayer |
| Le Drive partagé ou le dossier n'est pas proposé | Le noter avec une capture d'écran : c'est un résultat important |

### A2. Dossier de test (points 1 et 2)

**Créer le dossier de test**. L'appli crée dans « 2026 » un dossier `<date> Essai appli - À supprimer`,
un sous-dossier, et un petit fichier dans chacun. Contrôler dans l'appli Google Drive, puis lire les points
1 et 2 en bas de l'écran. **Le point 2 est décisif pour la suite.**

### A3. Envoi de plus de 5 Go, écran éteint

1. **Choisir un fichier du SSD** : une vidéo de plus de 5 Go.
2. Choisir **Wi-Fi seulement** ou **Wi-Fi et données mobiles**. Attention au forfait.
3. **Envoyer vers le dossier de test**, puis éteindre l'écran. L'appli lit d'abord tout le fichier pour
   calculer son empreinte : l'envoi commence ensuite.

### A4. Coupure et reprise

Pendant un envoi, activer le mode avion 5 minutes, puis le couper. L'envoi doit repartir seul, sans revenir
à zéro. Android peut attendre quelques minutes avant de le relancer.

### Liste des essais A

| N° | Essai | Réussite si | Résultat et date |
|---|---|---|---|
| A1 | Connexion avec le compte ESAM | « Connecté. Dossier choisi : 2026 » | |
| A2 | Dossier de test | Points 1 et 2 à **OK**, dossiers visibles dans Google Drive | |
| A3 | Envoi de plus de 5 Go, écran éteint | Vert, **Essai réussi** : l'empreinte donnée par Drive est identique | |
| A4 | Mode avion 5 minutes | Reprise seule, sans repartir de zéro, puis vert | |
| A5 | Débrancher le SSD pendant l'envoi, rebrancher, **Reprendre l'envoi** | « SSD débranché », puis reprise et vert | |
| A6 | Redémarrer le téléphone pendant un envoi | L'envoi reprend seul ou par **Reprendre l'envoi**, puis vert | |
| A7 | Envoi avec **Ralentir pour durer au moins 2 heures**, écran éteint tout du long | Vert, et point 4 à **OK** | |
| A8 | Plus de 7 jours après A1, **Vérifier l'autorisation** | Point 3 à **OK**, sans fenêtre de connexion | |
| A9 | Même fichier envoyé avec l'appli Google Drive, même lieu, même réseau | L'appli est au moins aussi rapide | |

- Pour A8, **ne pas appuyer entre-temps sur « Changer de compte ou de dossier »** : le délai de 7 jours
  repartirait de zéro.
- « Transfert terminé, non vérifié » n'est pas une réussite : Drive n'a pas donné l'empreinte.
- L'appli ne supprime rien sur Drive : effacer les dossiers de test à la main, dans Google Drive.

## 5. Envoyer les résultats

1. Onglet **Historique**, toucher chaque essai, **Partager le journal**. Deux fichiers : un détaillé, et un
   tableau lisible dans un tableur, avec une ligne par seconde.
2. Les adresses mail, jetons et identifiants Drive y sont masqués. Les noms des vidéos y restent.
3. Ne pas enregistrer ces fichiers sur la carte SD, ni dans le dépôt public sans les avoir relus.

Dans le journal détaillé de l'essai B, les valeurs utiles sont `verificationMethod`, `bytesFromDevice`,
`copyBytesPerSecond`, `readBusyMs`, `hashBusyMs` et `writeBusyMs` (l'étape la plus lente freine les autres).

## 6. Décision

- **Essai B réussi** (B1, B2 et B4) : la sauvegarde native est possible.
- **Essai A réussi** (A1 à A4, points 1 et 2 à OK) : l'envoi est possible. Les points 3 et 4 le confirment
  dans la durée.
- Si un seul des deux échoue, l'autre peut avancer.

## Sources

- Google : [audience et publication](https://support.google.com/cloud/answer/15549945?hl=en),
  [clients OAuth](https://support.google.com/cloud/answer/15549257?hl=en),
  [accès drive.file](https://developers.google.com/workspace/drive/api/guides/api-specific-auth),
  [sélecteur sur mobile](https://developers.google.com/workspace/drive/picker/guides/desktop-mobile-picker),
  [envois avec reprise](https://developers.google.com/workspace/drive/api/guides/manage-uploads)
- Android : [transferts lancés par l'utilisateur](https://developer.android.com/develop/background-work/background-tasks/uidt),
  [limite des services dataSync](https://developer.android.com/develop/background-work/services/fgs/timeout),
  [accès aux dossiers](https://developer.android.com/training/data-storage/shared/documents-files)
