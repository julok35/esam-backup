# Notes de version, appli Android

## 0.9.2-lot5 (versionCode 12)

À installer par-dessus la précédente, sans la désinstaller. Corrige l'ouverture sans carte et ajoute l'écran de panne ;
aucune autre fonction ne change. La `0.9.1-lot5` (versionCode 11), livrée à la main le 30 décembre 2026, portait le même
correctif, sans la dernière retouche de l'écran de panne : il s'ouvre maintenant sur ses boutons.

### Vu sur le téléphone le 30 décembre 2026

- **L'appli se fermait à l'ouverture, carte choisie mais débranchée**, si un fichier du SSD avait un jour été choisi
  dans l'essai d'envoi des Essais techniques. Ce fichier garde une autorisation en lecture seule, et la recherche de
  la carte branchée le prenait pour une carte. Le défaut existait déjà en 0.7. Corrigé : seul un dossier peut être
  une carte, et la recherche des supports ne peut plus fermer l'appli.
- **Écran de panne** : si l'appli s'arrête quand même, elle affiche à la place du message d'Android « L'appli s'est
  arrêtée », avec « Copier le rapport » et « Rouvrir l'appli ». Le rapport (version, téléphone, endroit du code)
  reste sur le téléphone : rien n'est envoyé. Vu seulement en image rendue par les tests, jamais sur un téléphone.
- Aucun essai sur ordinateur n'avait ouvert l'appli avec les données d'une version vraiment utilisée : quinze états
  de départ d'une 0.7 le font désormais (`StartupFrom07Test`).

## 0.9.0-lot5 (versionCode 10)

**À ne plus installer : elle peut se fermer dès l'ouverture**, voir ci-dessus. Contient tout le contenu de la `0.8.0-bilan`, ci-dessous, y
compris ses consignes de mise à jour. Essais : [lot 5](../docs/android-lot-5-essais.md), après l'essai de confiance.

### Nouveau

- **Ranger dans Drive**, depuis l'onglet Envoi : ouvrir, chercher, favoris et récents, créer un dossier ou une
  intervention, renommer, déplacer, mettre à la corbeille. Seulement les fichiers envoyés par l'appli.
- **Ajouter un dossier existant** : garder en favori le dossier d'un autre bénévole, choisi dans l'écran de Google.
- Un favori peut aussi remplacer un dossier d'arrivée perdu, avec « Choisir un autre dossier ».
- « Ranger dans Drive » remplace le bouton « Créer un dossier dans Drive » de la version précédente.
- Historique : durée, courbe, réseau et matériel de chaque travail, et **Comparer les vitesses**.

### Sécurité

- Un fichier mis à la corbeille depuis l'appli ne compte plus comme copie : la carte repasse à « Ne pas formater » avant même
  la demande à Google, et jusqu'à un nouvel envoi vérifié. Jamais de suppression définitive.
- Un dossier d'arrivée mis à la corbeille ou supprimé **dans Google Drive**, ou dont l'accès est retiré, est pris en compte dès que l'appli le voit : ce qui y était
  arrivé ne compte plus, même sans le SSD, et la carte repasse à « Ne pas formater » jusqu'à un nouvel envoi vérifié.
- « Vider la file » ne fait plus oublier où les fichiers sont arrivés : leur dossier perdu ensuite est décompté aussi.
- Une coupure, une panne de Google, un jeton ou un droit refusé ne changent jamais le bilan.
- Corbeille refusée sans le SSD qui a servi pour la carte, ou si la file d'envoi ne s'ouvre pas.
- Aucun rangement pendant une copie ou un envoi.
- Un fichier renommé ou déplacé avec l'appli est reconnu : il n'est pas renvoyé en double.
- Un fichier marqué « (abîmé, ne pas utiliser) » ne peut pas être renommé et ne compte jamais comme copie.

### À savoir

- Une mise à la corbeille ou une suppression faite directement dans Google Drive n'est vue que lorsque l'appli regarde ce dossier : en y
  envoyant, avant un départ, ou en l'ouvrant dans « Ranger dans Drive ». Pour une carte pas encore formatée, passer par
  l'appli. Après une réinstallation, elle ne sait plus quels fichiers étaient dans ce dossier.
- Ouvrir un dossier dans **Ranger dans Drive** contrôle aussi ce qui y manque ; sans réponse de Google, aucune carte n'est dite
  formatable. Le contrôle avant de partir relit les dossiers des envois passés, et dit en premier de ne pas formater les cartes concernées. Un fichier déplacé par l'appli est suivi dans son nouveau dossier.
- Un fichier ressorti de la corbeille ne compte de nouveau qu'après un renvoi par l'appli, qui ne transfère rien s'il est
  toujours dans Drive.

## 0.8.0-bilan (versionCode 9)

**Pas encore essayée sur un téléphone, une carte, un SSD ou le Drive réels.** Tout repose sur des tests sur
ordinateur. Avant de vous y fier : [essai de confiance](../docs/android-essais-telephone.md).

### À savoir d'abord : une relecture de vos cartes

Après la mise à jour, chaque carte déjà connue est **relue une fois en entier** à sa prochaine sauvegarde. Rien
n'est recopié, mais elle affiche « Ne pas formater » jusque-là. Même relecture pour des fichiers déjà copiés
depuis une autre carte. Ensuite, rien n'est relu. L'écran dit « à copier ou à contrôler ». Durée non mesurée sur
le téléphone.

### Avant de mettre à jour

1. Dans l'onglet **Envoi**, laissez la file finir ou videz-la : les fichiers mis en file par l'ancienne version ne
   sont pas comparés à la carte.
2. Installez par-dessus, sans désinstaller.
3. Une carte sauvegardée avec une ancienne version peut s'afficher « Ne pas formater » jusqu'à ce qu'elle soit
   analysée de nouveau et, au besoin, envoyée (bouton « Envoyer N fichiers vers Drive »).

### Nouveau

- Un bilan pour chaque carte, et non plus pour la dernière seulement. « Peut être formatée » seulement pour la
  carte branchée, relue, avec deux copies vérifiées.
- Contrôle avant de partir : accord Google, dossier et réseau vérifiés au lancement de « Sauvegarder et envoyer »,
  sans retarder la copie. Bouton « Autoriser les données mobiles ».
- Alerte batterie à 20 % puis 10 % quand le téléphone ne se recharge pas.
- L'envoi va dans le dossier de l'année de l'intervention, s'il a déjà été choisi une fois.
- « Créer un dossier dans Drive » depuis l'onglet Envoi quand la file est vide.
- Nouvelle présentation aux couleurs de l'ESAM, thèmes clair et sombre (bandeau bleu nuit la nuit), grandes polices.
- Pages allégées selon vos règles d'interface : plus de cadres autour des rubriques et des listes, boutons de même taille,
  textes alignés sur une seule ligne verticale, nom et état d'un support réunis.
- La réponse en grand, la raison dessous : « Vous pouvez partir », « Ne pas formater », « La carte peut être
  formatée dans l'appareil ».
- Dossier d'arrivée disparu, plein ou refusé : « Choisir un autre dossier » garde la liste et la continue ailleurs. Ce qui
  est déjà arrivé reste où il est et n'est pas renvoyé.
- Dossier d'arrivée à la corbeille ou introuvable : l'appli dit combien de fichiers y étaient déjà arrivés, ce qu'ils risquent et
  quoi faire.
- Notification d'envoi : « Mettre en pause », puis « Reprendre », sans ouvrir l'appli. La pause est prise en compte tout de suite, et sa
  notification revient après un redémarrage du téléphone, comme celle d'un envoi arrêté qui attend un geste.
- « Retiré de la file » se rattrape avec « Annuler » pendant une dizaine de secondes : le fichier reprend sa place et son avancement.
- Après « Se reconnecter à Drive », l'envoi reprend seul.
- Mots communs : « Reprendre » pour ce qui est arrêté ou en pause, « Relancer » pour ce qui a échoué.
- Historique : le nom de l'intervention et de l'appareil en titre, les travaux rangés par jour.
- Premier lancement : chaque onglet vide dit quoi faire en premier.
- Une sauvegarde sur le SSD seul n'est plus annoncée en vert ni par « Réussi » : elle dit « Copiée sur le SSD et vérifiée ».
- Fichier à recopier depuis la carte : le bouton « Ouvrir l'onglet Carte » remplace une relance inutile.
- Notifications coupées : l'appli le dit et mène au réglage, au lieu de promettre un son.
- Ce que vous avez saisi reste en place quand vous changez d'onglet.
- Accueil : avec un bilan à lire, la carte, le SSD et Drive tiennent en une ligne. Appuyez dessus pour en changer.
- Un seul fichier en échec se relance depuis son menu (trois points) quand il y en a plusieurs.
- Mauvais SSD branché : le bouton principal est « Changer de SSD », et non plus « Analyser la carte ».
- SSD plein : « Changer de SSD » est le bouton principal, et ouvre tout de suite le choix.
- Les trois supports s'appellent « Carte », « Disque dur » et « Cloud ».
- Onglet Fichiers : avant la première copie, trois points gris « pas encore copié » au lieu d'une croix rouge. La croix
  reste pour un fichier qui devrait être là.
- Envoi incomplet : « Ne pas formater la carte » est en haut, même après avoir fermé l'appli.
- Réglages : niveau de la batterie, et ce qu'il faut faire quand elle est faible.
- Corrigé : à la fin d'un envoi avec plusieurs échecs, le bilan et son « Ne pas formater » restaient cachés au-dessus de l'écran.

### Corrigé

- **Grave** : un fichier jamais copié pouvait être écarté parce qu'il avait le même nom, la même taille et presque
  la même date qu'une copie connue, alors que l'appli disait « Sauvegarde terminée ». Un fichier n'est plus écarté
  sans lecture que s'il a déjà été contrôlé sur cette carte.
- Dossier mis à la corbeille de Drive pendant un envoi : la suite ne part plus dans la corbeille, le fichier est renvoyé dans un
  dossier vivant.
- Drive ne reçoit plus deux fois le même fichier après un retrait annulé, un changement de dossier, ou quand le même dossier a
  été choisi de deux façons.
- Reprise d'un envoi dont le dossier est à la corbeille : l'appli le voit avant d'envoyer, au lieu de renvoyer tout le
  fichier pour rien.
- Fichier mis à la corbeille de Drive à chaque envoi : l'appli s'arrête après un seul nouvel essai, au lieu de quatre.
- Fichier arrivé abîmé alors qu'il venait d'être retiré ou envoyé ailleurs : il est renommé dans Drive, ou l'appli le dit,
  même après une pause ou un redémarrage. L'onglet Envoi le dit aussi quand la file est vide.
- Droit d'écriture retiré sur un dossier déjà utilisé : l'envoi s'arrête et l'explique, au lieu d'échouer fichier par fichier.
- Un fichier marqué « abîmé, ne pas utiliser » ne compte plus comme copie dans Drive : il est renvoyé.
- Le même contenu envoyé depuis deux SSD à la fois n'arrive plus en double, même si un autre fichier échoue entre-temps.
- « Se reconnecter à Drive » ne lève plus une pause demandée ; l'appli ne se ferme plus quand la file ne
  s'enregistre pas pendant une copie.
- Une toute première écriture des fiches de cartes coupée à moitié ne bloque plus « deux copies ».
- Des voyants verts à tort dans l'onglet Fichiers.
- Une file d'envoi qui ne s'ouvre pas (téléphone plein) n'empêche plus la copie vers le SSD. Ensuite, l'envoi ne
  part pas tout seul : analysez de nouveau la carte, ou passez par l'onglet Envoi.
- La copie ne peut plus annoncer un faux succès. En particulier : deux fichiers de même nom, taille et date dans
  deux dossiers ne sont plus confondus après un échec (dans l'onglet Fichiers, deux vrais doublons restent orange).
- Une carte remplacée par une autre efface aussitôt le bilan affiché, quand Android annonce le retrait.
- Un lecteur qui décroche à chaque lecture arrête la sauvegarde et le dit, au lieu de boucler.
- Un dossier du SSD illisible un instant ne fait plus oublier ses copies.
- Des fiches de cartes illisibles sont signalées.
- Onglet Fichiers : après un changement de carte ou de SSD, les voyants de l'ancien support ne restent plus affichés.
- Un fichier différent de la carte n'est plus annoncé envoyé. Un fichier abîmé dans Drive est renommé
  « (abîmé, ne pas utiliser) » et le bon est renvoyé. Rien n'est supprimé.
- Une copie abîmée sur le SSD est refaite à côté, sous un nom finissant par `_2`, à la sauvegarde suivante de la
  carte.
- Reprises après refus d'accès Google, coupure de réseau, Wi-Fi seul, SSD absent longtemps. Pas de doublon quand
  Drive tarde à montrer un fichier.
- Carte vide reconnue. Une carte échangée n'hérite plus du bilan de la précédente.
- « Wi-Fi uniquement » arrête aussi un envoi déjà parti avec les données mobiles.
- Fichiers de la carte très semblables (même nom, même taille, dates proches) : aucun n'est écarté sans relecture.
- Une ligne illisible de la file d'envoi reste en échec avec quoi faire ; une file qui ne s'ouvre pas est signalée.
- Un fichier abîmé que Drive refuse de renommer est nommé dans le bilan et l'onglet Envoi.
- Un seul « temps restant », le même sur l'écran, dans la file et dans la notification.
- Une heure de téléphone reculée ne bloque plus la file ; un dossier d'arrivée perdu est expliqué.
- La carte branchée est toujours nommée ; la dernière sauvegarde d'une autre carte n'a plus de coches vertes.
- Une file d'envoi qui ne s'ouvre pas s'affiche en rouge, avec « Réessayer ».
- Un échec déjà réparé ne compte plus dans l'avancement de l'envoi.
- Les vols incomplets nomment aussi les fichiers illisibles et ceux qui manquent dans Drive.
- Un SSD qui vient d'être choisi ne repasse plus à « à choisir » quand une lecture plus ancienne finit après.
- Sauvegarde interrompue tout au début, ou finie sans un seul fichier copié : l'écran ne parle plus d'un « autre SSD » alors que c'est le bon.

### Tests

- Les tests d'écran ne redessinent plus depuis un autre fil : fin des échecs au hasard « performMeasureAndLayout called during measure layout ».

### À savoir

- Une suppression faite directement dans Google Drive n'est pas détectée par le bilan de la carte.
- La corbeille, le renommage et le déplacement dans Drive n'étaient pas dans cette version : voir `0.9.0-lot5`.

## Versions précédentes

D'après l'historique du dépôt.

| Version | Date | Contenu |
|---|---|---|
| 0.7.0-fichiers | 29 décembre 2026 | Réunion des écrans repensés et de l'onglet Fichiers |
| 0.6.0-ergonomie | 29 décembre 2026 | Écrans repensés pour le terrain, action principale en bas |
| 0.5.0 (deux variantes) | 29 décembre 2026 | Choix des fichiers par lesquels commencer et envoi pendant la copie ; onglet Fichiers et voyants |
| 0.4.0-lot4 | 28 décembre 2026 | Sauvegarde d'une carte entière et enchaînement avec l'envoi |
| 0.2.0-lot2 | 28 décembre 2026 | File d'envoi vers Drive, dossiers complets |
| 0.1.0 à 0.1.2-lot1 | 27 décembre 2026 | Essais de faisabilité : copie vers le SSD, envoi vers Drive |
