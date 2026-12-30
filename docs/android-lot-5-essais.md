# Appli Android, lot 5 : essais sur le Galaxy S24 Ultra

- **Ranger dans Drive** : chercher, garder des favoris, créer un dossier, renommer, déplacer, mettre à la corbeille.
- **Batterie** : alerte sonore pendant un travail.
- **Historique** : courbe de chaque travail, et comparaison des vitesses.
- **Nouvelle année** : rappel quand le dossier choisi est celui de l'année passée.

**Rien de ce qui suit n'est encore validé sur le téléphone ni sur le vrai Drive.** Les tests automatiques passent
par un faux Drive et un Android simulé.

Installer la version `0.9.1-lot5` : voir [« Avant de commencer »](android-lots-2-3-4-essais.md#avant-de-commencer).

## Ranger dans Drive

Onglet **Envoi**, bouton **Ranger dans Drive**. Utiliser des fichiers d'essai, dans un dossier d'essai.

| N° | Essai | Réussite si | Résultat et date |
|---|---|---|---|
| R1 | Ouvrir le dossier de l'année, puis une intervention envoyée par l'appli | Les fichiers sont ceux de Google Drive. Ceux des autres n'apparaissent pas, ou sans case à cocher | |
| R1b | Dans le dossier de l'année, **Nouvelle intervention** : date, animal, lieu | Un dossier au nom convenu, sans rien envoyer | |
| R2 | Chercher un animal, puis une commune | L'intervention est trouvée, puis s'ouvre | |
| R3 | Renommer un fichier, sans taper `.MP4` | Nouveau nom dans Google Drive, extension gardée | |
| R4 | Créer un dossier, y déplacer deux fichiers | Fichiers présents au nouvel endroit seulement | |
| R4b | Après R3 et R4, renvoyer les mêmes fichiers du SSD vers leur premier dossier | **Déjà dans Drive** : rien n'est envoyé en double. Le bilan de la carte n'a pas changé | |
| R5 | Mettre un fichier à la corbeille | Confirmation demandée, puis fichier dans la corbeille de Google Drive, d'où il peut être restauré | |
| R6 | Après R5, onglet **Carte**, pour une carte à deux copies vérifiées dont vient ce fichier | Le bilan est revenu à **Ne pas formater**, carte branchée comme dans **Cartes connues** | |
| R7 | Après R6, **Analyser la carte**, puis **Envoyer 1 fichier vers Drive** | Seul le fichier retiré est renvoyé, puis deux copies vérifiées | |
| R7b | SSD débranché, mettre à la corbeille un autre fichier de la carte. Rebrancher le SSD, recommencer | D'abord refusé : **Branchez le SSD**, et le fichier reste dans Drive. Ensuite accepté, avec **Ne pas formater** | |
| R7c | En mode avion, mettre un fichier à la corbeille | Échec annoncé, fichier toujours dans Drive, et **Ne pas formater** quand même : c'est voulu | |
| R8 | Pendant une copie ou un envoi, ouvrir le rangement | Renommer, déplacer et corbeille impossibles, avec l'explication | |
| R9 | **Ajouter un dossier existant** : choisir dans Google un dossier créé par un autre bénévole | Il apparaît dans les favoris. Le dossier de l'année n'a pas changé | |
| R10 | Après R9, envoyer un fichier d'essai dans ce favori | Il arrive dans ce dossier | |
| R10b | Mettre à la corbeille de Drive un dossier d'essai pendant qu'un envoi en pause y va, reprendre, puis **Choisir un autre dossier** et toucher un favori | La liste arrive dans le favori. S'il porte le nom de l'intervention, il est complété sans second dossier dedans | |
| R10c | Avec une carte d'essai affichée **peut être formatée** : dans Google Drive, mettre le dossier de son intervention à la corbeille, puis lancer un autre envoi vers cette intervention | La carte repasse à **Ne pas formater** | |
| R10d | Après R10c, sortir le dossier de la corbeille, analyser de nouveau la carte, puis envoyer | Toujours **Ne pas formater** avant l'envoi. Ensuite, **peut être formatée** | |
| R10e | Comme R10c, mais **Vider la file** avant de mettre le dossier à la corbeille, puis ouvrir ce dossier dans **Ranger dans Drive** | La carte repasse à **Ne pas formater** | |
| R10f | Carte d'essai affichée **peut être formatée** : dans Google Drive, mettre à la corbeille **un seul** de ses fichiers, puis ouvrir son dossier dans **Ranger dans Drive** | La carte repasse à **Ne pas formater** | |
| R10g | Pareil, avec le dossier de l'intervention, puis ouvrir le dossier de l'année | La carte repasse à **Ne pas formater** | |
| R10h | Déplacer un fichier avec l'appli, puis mettre son **nouveau** dossier à la corbeille et l'ouvrir dans l'appli | La carte repasse à **Ne pas formater** | |
| R10i | Avec un compte Google d'essai qui ne voit pas les dossiers de l'ancien : se connecter, puis ouvrir l'ancien dossier par un favori | Les cartes de l'ancien compte repassent à **Ne pas formater** : c'est voulu | |
| R10j | Carte d'essai affichée **peut être formatée** : ouvrir son dossier dans **Ranger dans Drive**, mettre un de ses fichiers à la corbeille dans Google Drive, puis renommer un autre fichier avec l'appli | La carte repasse à **Ne pas formater** | |
| R10f | Avec une carte d'essai affichée **peut être formatée** : supprimer définitivement le dossier de son intervention dans Google Drive, puis lancer un autre envoi vers cette intervention | La carte repasse à **Ne pas formater** | |
| R10g | Avec une carte d'essai affichée **peut être formatée** : en mode avion, ouvrir son dossier dans **Ranger dans Drive** | Une erreur de connexion, et le bilan de la carte ne change pas | |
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
- Un fichier ou un dossier mis à la corbeille, supprimé ou déplacé directement dans Google Drive n'est vu que lorsque l'appli regarde :
  - **ouvrir le dossier de l'intervention** dans **Ranger dans Drive** : l'appli demande à Google ce qui y manque, un par un,
    fichiers et sous-dossiers, 50 au plus à la fois. **Tant qu'il en reste sans réponse de Google, aucune carte n'est dite
    formatable**, même après avoir fermé l'appli : rouvrir un dossier avec du réseau continue le contrôle. Chercher un nom ne
    suffit pas ;
  - **contrôle avant de partir** : il relit les dossiers des envois passés, 40 au plus, en 8 secondes au plus, les plus récents d'abord.
    Il ne voit pas un fichier jeté seul ;
  - **envoi** vers ce dossier.

  **Pour une carte pas encore formatée, passer par l'appli.** « Vider la file » n'y change rien : elle retient où ses fichiers sont
  arrivés. Une réinstallation, ou une file vidée avec une version plus ancienne, le lui fait oublier.
- Quand un dossier est perdu et que Google ne répond pas pour les autres, aucune carte n'est dite formatable. Ouvrir le dossier de
  l'année dans **Ranger dans Drive** avec du réseau suffit à lever ce doute.
- Changer de compte Google peut faire repasser au rouge les cartes envoyées avec l'ancien compte : le nouveau ne voit pas ces dossiers.
  C'est voulu.
- Un dossier introuvable, supprimé ou dont l'accès est retiré, compte comme perdu : la carte repasse à « Ne pas formater ».
  Une coupure de réseau ou une panne de Google ne change rien.
- Google vide la corbeille au bout de 30 jours ([aide de Google Drive](https://support.google.com/drive/answer/2375102)).
- Un fichier restauré depuis la corbeille de Google Drive reste décompté, jusqu'à son renvoi par l'appli. S'il est
  encore dans Drive, ce renvoi ne transfère rien : l'appli le vérifie et le compte de nouveau.
- Si le même contenu a un autre exemplaire dans Drive, il est décompté aussi, par prudence. Le renvoyer suffit.
- Pas de mise à la corbeille sans le SSD qui a servi pour la carte : l'appli doit d'abord corriger sa fiche.
  Avec un autre SSD, elle refuse aussi, si ce téléphone se souvient encore de l'envoi de cette carte.
- Un fichier que l'appli a nommé « (abîmé, ne pas utiliser) » garde ce nom : elle refuse de le renommer. Même déplacé,
  il ne compte jamais comme une copie. Il peut être mis à la corbeille.
- Fichier déplacé, puis son premier dossier supprimé et la file d'envoi vidée : un renvoi en ferait un second exemplaire.
- Les vitesses d'avant la version `0.9.0-lot5` n'ont ni appareil ni matériel : elles ne sont pas comparées par ces critères.
