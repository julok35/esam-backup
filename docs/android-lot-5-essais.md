# Appli Android, lot 5 : essais sur le Galaxy S24 Ultra

- **Ranger dans Drive** : chercher, garder des favoris, créer un dossier, renommer, déplacer, mettre à la corbeille.
- **Batterie** : alerte sonore pendant un travail.
- **Historique** : courbe de chaque travail, et comparaison des vitesses.
- **Nouvelle année** : rappel quand le dossier choisi est celui de l'année passée.

**Rien de ce qui suit n'est encore validé sur le téléphone ni sur le vrai Drive.** Les tests automatiques passent
par un faux Drive et un Android simulé.

Installer la version `0.7.0-lot5` : voir [« Avant de commencer »](android-lots-2-3-4-essais.md#avant-de-commencer).

## Ranger dans Drive

Onglet **Envoi**, bouton **Ranger dans Drive**. Utiliser des fichiers d'essai, dans un dossier d'essai.

| N° | Essai | Réussite si | Résultat et date |
|---|---|---|---|
| R1 | Ouvrir le dossier de l'année, puis une intervention envoyée par l'appli | Les fichiers sont ceux de Google Drive. Ceux des autres n'apparaissent pas, ou sans case à cocher | |
| R2 | Chercher un animal, puis une commune | L'intervention est trouvée, puis s'ouvre | |
| R3 | Renommer un fichier, sans taper `.MP4` | Nouveau nom dans Google Drive, extension gardée | |
| R4 | Créer un dossier, y déplacer deux fichiers | Fichiers présents au nouvel endroit seulement | |
| R5 | Mettre un fichier à la corbeille | Confirmation demandée, puis fichier dans la corbeille de Google Drive, d'où il peut être restauré | |
| R6 | Après R5, onglet **Carte**, pour une carte à deux copies vérifiées dont vient ce fichier | Le bilan est revenu à **Ne pas formater** | |
| R7 | Après R6, **Analyser la carte**, puis **Sauvegarder et envoyer** sur la même intervention | Seul le fichier retiré est renvoyé, puis deux copies vérifiées | |
| R8 | Pendant une copie ou un envoi, ouvrir le rangement | Renommer, déplacer et corbeille impossibles, avec l'explication | |
| R9 | **Ajouter un dossier existant** : choisir dans Google un dossier créé par un autre bénévole | Il apparaît dans les favoris. Le dossier de l'année n'a pas changé | |
| R10 | Après R9, envoyer un fichier d'essai dans ce favori | Il arrive dans ce dossier | |
| R11 | **Ouvrir dans Google Drive** | Le bon dossier s'ouvre dans l'appli Google Drive | |

## Batterie, historique, année

| N° | Essai | Réussite si | Résultat et date |
|---|---|---|---|
| H1 | Copie ou envoi, sans chargeur, batterie sous 20 %, écran éteint | Une alerte sonore, pas répétée sans cesse. Elle disparaît une fois le téléphone branché | |
| H2 | **Historique**, toucher un travail terminé | Durée, vitesses, appareil, réseau et matériel justes, courbe affichée | |
| H3 | **Comparer les vitesses**, après deux cartes ou deux lecteurs différents | Le plus rapide est bien celui observé | |
| H4 | Noter le nom du matériel affiché pour le lecteur et le SSD | On reconnaît le matériel branché | |
| H5 | En janvier, ouvrir l'onglet **Envoi** sans avoir changé de dossier | Un rappel propose de choisir le dossier de la nouvelle année | |

## Limites connues

- L'appli ne renomme, ne déplace et ne met à la corbeille que **les fichiers qu'elle a envoyés**. Les dossiers et les
  fichiers des autres se rangent dans Google Drive.
- Elle ne déplace rien d'un Drive partagé à un autre.
- Un fichier mis à la corbeille directement dans Google Drive n'est pas décompté du bilan de la carte. **Pour un fichier
  dont la carte n'est pas encore formatée, passer par l'appli.**
- Un fichier restauré depuis la corbeille de Google Drive reste décompté, jusqu'à son renvoi par l'appli.
- Les vitesses d'avant la version `0.7.0-lot5` n'ont ni appareil ni matériel : elles ne sont pas comparées par ces critères.
