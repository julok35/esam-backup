# Écrans du lot 5 : passe de design

Passe du 30 décembre 2026 : audit puis polish du skill impeccable, et ensuite les quinze règles de `REGLES-INTERFACE.md`.
Images de test, sans carte, compte ni SSD réels : **rien n'a été vu sur un téléphone**.
Pour produire les images : `ESAM_CAPTURES=<dossier> ./gradlew :app:testDebugUnitTest`, depuis `android/`.
Suffixes : `-nuit`, `-jour`, `-police-200` (police doublée), `-large` (tablette), `-paysage` (téléphone couché).

## Ce que chaque écran doit faire passer

**Ranger dans Drive, accueil**
- Compte le plus : retrouver une intervention, par la recherche ou le dossier de l'année.
- Va ensemble : année, favoris et dossiers récents, trois listes de lignes identiques.
- Peut attendre : ajouter le dossier d'un autre bénévole, en bas.

**Ranger dans Drive, un dossier**
- Compte le plus : les fichiers, et l'action qui suit ce qui est coché.
- Va ensemble : déplacer, renommer et corbeille, dans la zone du bouton.
- Peut attendre : le favori, et l'ouverture dans Google Drive.

**Fenêtre « Mettre à la corbeille ? »**
- Compte le plus : la carte repasse à « Ne pas formater ».
- Va ensemble : le délai de 30 jours et l'absence de retour par l'appli.
- Peut attendre : rien. Le bouton plein garde le fichier.

**Renommer, nouveau dossier, nouvelle intervention**
- Compte le plus : le nom saisi.
- Va ensemble : l'ancien nom ou le dossier d'accueil, et le champ.
- Peut attendre : rien d'autre à l'écran.

**Historique, détail d'un travail**
- Compte le plus : le résultat, lisible sans ouvrir la ligne.
- Va ensemble : vitesses, durée, appareil et matériel, puis la courbe.
- Peut attendre : le partage du journal.

**Comparer les vitesses**
- Compte le plus : la vitesse moyenne, au bord droit.
- Va ensemble : les lignes d'un même critère (appareil, matériel, réseau).
- Peut attendre : la règle de calcul, en bas.

**Rappel d'année**
- Compte le plus : le dossier où partent les envois.
- Va ensemble : l'année actuelle et celle à choisir.
- Peut attendre : tout le reste. Le rappel n'empêche pas d'envoyer.

**Alerte de batterie**
- Compte le plus : brancher une alimentation sur le hub.
- Va ensemble : le niveau et la conséquence pour le SSD et la carte.
- Peut attendre : rien. Batterie en charge, une ligne neutre suffit.

## Constats et corrections de cette passe

P1 gêne l'usage, P2 se corrige avant la livraison.

| Constat | Correction | Preuve |
|---|---|---|
| P1 Téléphone couché, « Renommer » coupé en « Renomm / er » : seule la taille de police décidait, pas la place | « Renommer » et « Corbeille » passent l'un sous l'autre dès que la largeur manque | `rangement-3-fichier-coche-paysage` |
| P1 « Ne formatez pas leur carte » sous une remarque sur l'année, à « Où l'envoyer ? » | L'alerte sur la carte passe en premier. Au choix du dossier de l'année, une seule alerte dit les deux | `envoi-autre-dossier-4-autre-annee`, `envoi-autre-dossier-1-annee` |
| P2 Rappel d'année signalé par la couleur seule | Signe d'alerte devant la phrase | `envoi-rappel-annee` |
| P2 « 0 fichier mis à la corbeille de Drive. » | « Aucun fichier mis à la corbeille de Drive. » | `rangement-12-corbeille-refusee` |
| P2 Corbeille refusée pour plusieurs fichiers : les lignes n'auraient pas toutes eu le même poids | Le résultat en titre, puis un refus par ligne, de même rang | `rangement-12-corbeille-refusee` (un seul refus) |
| P2 « Et 1 autres refus. » | « Et 1 autre refus. » | Lecture du code, sans image |
| P2 Détail de l'historique : deux vitesses sur une phrase coupée avant sa valeur | Une donnée par ligne : vitesse moyenne, vitesse maximale, durée | `historique-2-detail-nuit` |
| Écrans jamais vus en largeur, ni sans connexion, ni sans rien à comparer | Images et tests ajoutés. Seul défaut trouvé : le premier de ce tableau | `rangement-*-large`, `rangement-*-paysage`, `rangement-15-pas-connecte`, `historique-*-large`, `historique-4-comparaison-vide` |
| Fenêtre de corbeille jamais vue en plein jour ni en police doublée | Rien à corriger : texte entier, boutons entiers | `rangement-5-corbeille-jour-police-200` |

Aucune règle de sécurité ni condition de « peut être formatée » n'est touchée : textes, ordre et mise en page seulement.
Les corrections d'avant cette passe sont dans `docs/android-design-corrections.md`, « Écrans du lot 5 ».

## Règles non suivies, et pourquoi

| Règle | Où | Raison |
|---|---|---|
| R1 un seul signal | Fichier coché : fond et case | La case seule se voit mal avec des gants ou en plein soleil |
| R6 bouton de 1 à 3 mots | « Ajouter un dossier existant », « Ouvrez un dossier ou cherchez » | « existant » le distingue de « Nouveau dossier » ; le second est un bouton éteint qui dit quoi faire |
| R6 aide d'une ligne | « Seuls les envois de l'appli et les dossiers que vous lui avez désignés apparaissent. » | Sans elle, un fichier absent de la liste passerait pour perdu |
| R6 texte minimal | Fenêtre de corbeille, deux phrases longues | R7 : toutes les conséquences avant un geste que l'appli ne peut pas annuler |

## Pas fait

- Aucun essai sur le S24 Ultra, ni avec TalkBack, ni avec des gants, ni au soleil.
- Le mouvement entre deux dossiers n'a jamais été vu.
- Les étapes d'impeccable qui interrogent l'utilisateur ont été remplacées par `PRODUCT.md`, `DESIGN.md` et le cahier des charges.
