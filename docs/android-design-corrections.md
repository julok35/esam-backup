# Passe de design Android : constats, corrections, preuves

Images de test, sans carte, compte ni SSD réels. **Rien n'a été vu sur un téléphone.** « Avant » est le commit `64ab060`.
Les constats P0-1 à P2-14 viennent de `docs/android-critique-ecrans.md` (les deux passes de la critique indépendante) ;
ceux en « D » ont été trouvés pendant cette passe.

Preuve : un nom d'image, sous `captures-design/avant/` et `captures-design/apres/` s'il est en **gras**, sinon à
produire avec `ESAM_CAPTURES=<dossier> ./gradlew :app:testDebugUnitTest` ; ou le nom d'un test.

## Tableau

| Constat | Correction | Preuve |
|---|---|---|
| P0-1 Rouge et vert l'un sous l'autre dans Envoi | Un seul bloc orange : les fichiers sont arrivés, un autre est à supprimer | **envoi-abime** |
| P0-2 « Réussi et vérifié » en vert avec une seule copie | « Copiée sur le SSD et vérifiée », neutre ; la notification dit s'il ne faut pas formater | **etat-historique-ouvert** ; test « titre de la notification de fin » |
| P0-3 « Carte jamais sauvegardée » au-dessus de sa sauvegarde | Dit que ses fichiers ne sont pas sur le SSD branché, et lequel brancher | **carte-7-bilan** ; `carte-autre-ssd` |
| P1-1 « Carte pas encore lue » ressemble à un verdict | « Lecture de la carte en cours. » avec un signe d'attente. « Ne pas formater » reste | `carte-1-prete`, si l'image est prise avant la fin de la lecture (ce n'est plus le cas de celle du dépôt) |
| P1-2 Le bouton plein fait écrire sur un support douteux, deux alertes de même poids | « Choisir un autre support » devient le bouton plein. « Ne pas formater » reste, sur une ligne sous la question | **dur-question-ssd** |
| P1-3 « Vous pouvez partir » en alerte | Neutre, « sans envoi pour l'instant » ; « Départ possible, envoi non garanti » si Drive n'a pas répondu | **raccord-10-depart-avertissement** |
| P1-4 Le bouton ne suit pas le conseil | « Ouvrir l'onglet Carte » en bouton plein | **envoi-recopier** |
| P1-5 « Ne pas formater » disparaît après réouverture | La phrase revient dans le bilan d'un envoi incomplet | `envoi-bilan-1-rouvert` |
| P1-6 « Tout est arrivé » : tout quoi ? | « Les fichiers de cette liste », et renvoi vers l'onglet Carte avant de formater | test « bilan de fin, vols incomplets nommes en entier » |
| P1-7 Il manque une copie, seul « Fermer » est proposé | « Se connecter à Drive » ou « Ouvrir l'onglet Envoi » | `dur-deja-sauvegardee` |
| P1-8 « Puis relancez » sans bouton de ce nom | Le texte nomme le bouton « Analyser la carte », ou dit « reprenez » | `dur-incomplete` |
| P1-9 SSD plein, bouton éteint sans raison | « Pas assez de place sur le SSD » et « Changer de SSD » | **dur-ssd-plein** |
| P1-10 Dossier Drive disparu | « Choisir un autre dossier » garde la liste, décrit plus bas | `envoi-dossier-perdu-1` |
| P1-11 Coches vertes sans relecture | Vert seulement si la carte et le SSD branchés le confirment ; sinon « Au dernier contrôle » | **raccord-1-autre-carte**, **carte-8-deux-copies** |
| P2-1 Trois noms de plus pour les supports | **Fait, décision de Julien** du 30 décembre 2026 : « Carte », « Disque dur », « Cloud » en titre, le nom du support dessous | **carte-1-prete**, **etat-fichiers-ssd** |
| P2-2 Bouton plein alors que tout est fini | Contour, « Analyser de nouveau » | **carte-8-deux-copies** |
| P2-3 La ligne Drive ne se touche pas | Elle ouvre l'onglet Envoi | **premier-1-carte** |
| P2-4 « 5678-EF00 » incompréhensible | « sans nom (5678-EF00) », dans la réponse et dans la ligne de la carte | **raccord-1-autre-carte** |
| P2-5 Dossier du même jour peu visible | Phrase avant le choix | **carte-2-analysee** |
| P2-6 « Comparez avec l'appareil » en gris | Couleur du texte principal | **carte-2-analysee** |
| P2-7 « En pause » pour un SSD débranché | « SSD débranché » | **envoi-cours-3-ssd** |
| P2-8 Bouton commun après toutes les causes | « Relancer tous les échecs » en tête, plus de bouton sur chaque ligne | **envoi-dix-mille** |
| P2-9 Guillemet seul, « Vider la file » décalé | Même bord gauche, noms coupés après un tiret bas | **envoi-abime** |
| P2-10 Croix rouge avant toute sauvegarde | **Fait, décision de Julien** du 30 décembre 2026 : trois points gris « pas encore copié ». Rouge si le fichier devrait être là, ou au moindre doute | `fichiers-jamais`, `fichiers-4-legende` ; test « neutre avant toute sauvegarde de la carte » |
| P2-11 Choix du support dans les sous-dossiers | Caché dans un sous-dossier | `fichiers-2-voyants` |
| P2-12 Essais techniques | A avant B, une phrase par essai, un bouton plein, raison sous un bouton éteint | **essais** |
| P2-13 Rien sur les notifications ni la batterie | Sections Notifications et Batterie | **reglages** ; `reglages-notifications-coupees`, `etat-batterie-faible` |
| P2-14 « Historique » près du bord | Libellés réduits. **Partiel** : reste juste en police doublée | **carte-1-prete** |
| Audit : chaque alerte s'annonce | Seuls les réponses, lectures et échecs s'annoncent. **Jamais écouté avec TalkBack** | `Notice`, `Components.kt` |
| Audit : police du bandeau plafonnée | **Gardé** : elle se couperait | `double-police-1-bilan` |
| Audit : couleurs des courbes hors thème | Placées dans `Theme.kt` | `dur-courbe` |
| D1 **Le bilan d'un envoi fini avec des échecs restait caché au-dessus de l'écran**, « Ne pas formater » compris | La liste montre ce qui arrive en haut, sauf si l'on a déjà fait défiler | test « envoi fini avec des echecs », en échec sans la correction |
| D2 Saisies perdues en changeant d'onglet | Gardées, jamais d'une analyse à l'autre | test « saisies gardees », en échec sans la correction |
| D3 Un son est promis même notifications coupées | L'appli le dit et mène au réglage | `copie-notifications-coupees` |
| D4 Premier lancement sans consigne | Chaque onglet vide dit quoi faire | **premier-1-carte**, **premier-2-envoi** |
| D5 Échec de Drive en jargon, le bon geste en dernier | « Vérifiez le réseau, puis réessayez », le code à la fin | `etat-fichiers-drive` |
| D6 Calendrier trop haut, téléphone couché | La date s'écrit au clavier | `calendrier-paysage` |
| D7 Historique sans repère de jour | Rangé par jour | **etat-historique-ouvert** |

| D8 Accueil trop long avec un bilan, état des supports sous le bord | Une ligne qui s'ouvre, avant le bilan | **carte-7-bilan**, **carte-6-interrompue** ; test « accueil avec un bilan » |
| D9 Consigne de la copie coupée par le bouton | Avant le nom du dossier, textes de départ plus courts | **raccord-10-depart-avertissement** |
| D10 Demande de reconnexion qui remplit l'écran en police doublée | Le texte ne répète plus le bouton | **raccord-16-police-2** ; `envoi-accord-police-2` |
| D11 Rythme plat, 12 dp partout | 8 dp dans l'avancement, 20 dp avant la consigne, moins de vide au-dessus du pourcentage | **carte-4-en-cours** |
| D12 Consignes importantes en gris | Couleur du texte principal | **carte-4-en-cours**, **carte-2-analysee** |
| D13 « En échec » en couleur seule | Signe ajouté devant le mot | **envoi-echecs-1-haut** |
| D14 Nom d'appareil en capitales | Tel qu'écrit : « Carte reconnue : Drone M30T » | **raccord-9-rien-deux-copies** |
| D15 Trois apparences pour une ligne de dossier ou de fichier | Une seule (`rowPanel`, `FolderRow`) | `fichiers-1-racine`, `dur-destination` |
| D16 Icônes fixes, décalées de leur ligne | Elles suivent la police, centrées sur la première ligne | `double-police-1-bilan` |
| D17 Recul causé par ma passe : « Commune ou lieu » sous le bord | Phrases plus courtes, champs regroupés | **carte-2-analysee**, `raccord-7-analyse` ; test « les trois champs tiennent sans defiler » |
| D18 Essai B : bouton principal coupé | Fixe en bas, avec ce qui manque ; « Chercher les vidéos » reste visible | **essais** ; test « essai B, son bouton est fixe en bas » |
| D19 Dossier refusé : « Vider la file », cité dans la phrase, passait sous le bord | Phrase plus courte | `envoi-dossier-perdu-3` |

Contrôle de hauteur : les 110 images de même nom qui ont changé, avant et après côte à côte, taille normale. Restent
deux cas où une alerte en tête repousse les champs « Animal » et « Lieu » : `carte-file-fermee` et `raccord-20-fiches-illisibles`.
Le choix sélectionné et le bouton y restent visibles. Laissé tel quel : il manque environ 118 et 186 points, et descendre
« Comparez avec l'appareil » n'en rendrait que 52. Il faudrait raccourcir l'alerte ou cacher ce qui va être copié.

## Seconde critique indépendante (32/40, audit 17/20)

Section « Seconde passe » de `docs/android-critique-ecrans.md`, faite sur `ed205de`. Elle corrige aussi P0-3, P1-5, P1-8,
P1-9, P2-4, P2-5, P2-6 et P2-12 du tableau ci-dessus.

| Constat | Correction | Preuve |
|---|---|---|
| S-1 Champs du dossier sous le bord | D17. Le choix sélectionné reste visible partout | **carte-2-analysee**, **dur-ssd-plein**, `raccord-20-fiches-illisibles`, `grands-caracteres` |
| S-2 Mauvais SSD, le bouton dit d'analyser | Bouton plein « Changer de SSD », puis « Analyser quand même ». Ligne « Carte branchée, autre SSD » | `carte-autre-ssd` et son test |
| S-3 Appli rouverte, « Ne pas formater » sous les échecs | En tête, sur une ligne ; la cause reste visible, même en police doublée | **envoi-echecs-1-haut**, `double-police-3-file` ; test « echecs visibles sans defiler » |
| S-4 Dossier Drive perdu | Texte seulement (D19). Le fond : voir les propositions | `envoi-dossier-perdu-3` |
| T-1 Essai B coupé | D18 | **essais** |
| T-2 Ligne des supports trop haute en grande police | Après la dernière sauvegarde dès la police 1,5 | `raccord-1-police-2`, `double-police-1-bilan` |
| T-3 Trois alertes pour un problème | La consigne, la cause, puis un bloc neutre | **envoi-recopier** |
| T-4 SSD plein, texte et bouton en désaccord | « Changer de SSD » en bouton plein, la raison au-dessus | **dur-ssd-plein** |
| T-5 « Relancez » sans bouton de ce nom | « Appuyez sur « Analyser la carte » » | texte dans `BackupJob.kt`, `BackupRunner.kt` |
| T-6 « 9999-0000 » sans explication | « un support sans nom (9999-0000) » | **dur-question-ssd** |
| T-7 « Réglage Google Cloud » | « Prévenez le responsable de l'appli (code : ...) ». Le détail technique reste pour lui si Google ne reconnaît pas l'appli | `etat-fichiers-drive` |
| T-8 « Drive pas connecté » sous deux copies vérifiées | Seulement la place libre | **carte-8-deux-copies** |
| T-9 Dossier vide, bouton « Cochez... » | « Revenir en arrière », le geste que dit le message | `dur-dossier-vide` |
| T-10 « Historique » près du bord, police doublée | Rien changé : à juger sur le téléphone, comme conseillé | - |

## Écrans du lot 5, mêmes règles

| Écran | Aligné | Preuve |
|---|---|---|
| Ranger dans Drive | Lignes de dossier et de fichier communes, états vides, raison écrite quand « Renommer » est éteint | `rangement-1` à `rangement-4` |
| Corbeille | « Ne pas formater la carte d'origine » en tête, même si Google refuse ensuite | `rangement-12-corbeille-refusee` et son test |
| Drive pas connecté | « Ouvrir l'onglet Envoi » en bouton plein | lecture du code, sans image |
| Comparer les vitesses | État vide commun | `historique-3-comparaison` ; état vide sans image |

## Troisième critique indépendante (34/40, audit 17/20)

| Constat | Correction | Preuve |
|---|---|---|
| U-1 SSD plein : « Changer de SSD » ramenait à l'accueil, sans rien ouvrir | Le bouton ouvre le choix. SSD choisi : accueil, pour une nouvelle analyse. Choix annulé : rien ne bouge | test « SSD plein, le bouton ouvre le choix du SSD » |
| U-3 Police doublée : « Refaites la sauvegarde » sous le bord | Le geste d'abord, la raison ensuite. La fin de la phrase se lit encore en défilant | `envoi-echecs-police-2` |
| U-5 « Sans animal ni lieu : « à renommer » » peu clair | « Ni animal ni lieu : dossier « à renommer ». » | **carte-2-analysee** |

## Le diagnostic de départ, point par point

| Point | Fait ? | Preuve |
|---|---|---|
| 1. Base solide, à garder | Gardée : couleurs, polices, verdicts, une action en bas | toutes les images |
| 2. Rythme plat | Oui, dans la copie. Les formulaires gardent 12 dp | D11 |
| 3. Consignes en gris | Oui | D12 |
| 4. États en couleur sans icône | Oui | D13 |
| 5. Nom d'appareil en capitales | Oui | D14 |
| 6. Trois apparences d'une même ligne | Oui | D15 |
| 7. États vides et lecture | Oui | D4 |
| 8. Saisie perdue entre onglets | Oui | D2 |
| 9. Icônes et police | Oui | D16 |
| 10. Notifications coupées, calendrier | Oui | D3, D6 |

## Bonnes pratiques appliquées

| Pratique (fiches du skill `impeccable`) | Où |
|---|---|
| Une réponse, un geste principal par écran | partout |
| Le bouton plein ne fait rien perdre | question du SSD, arrêt, abandon |
| L'essentiel visible sans défiler | accueil, copie, envoi fini |
| Le détail replié, l'état toujours visible | supports, vitesse, fichiers arrivés |
| La couleur jamais seule, le vert seulement prouvé | file, bilan, historique |
| Un état vide dit quoi faire | premier lancement |
| Un message dit le geste, sans jargon | échecs, SSD plein, Google |
| Grande police, paysage et grande largeur vérifiés | images `police`, `paysage`, `etat-large-*` |
| Mouvement sobre, coupé avec les animations d'Android | onglets, détails repliés |

**Relecture finale (`polish`)** : elle a donné D11, la phrase unique « Lu sur la carte » et le retrait d'un import inutile.

## Écarté, et pourquoi

| Constat | Ce qui s'y oppose |
|---|---|
| P1-2 Cacher « Ne pas formater » pendant la question | Interdit de changer le moment d'un verdict. Réduit à une ligne |

## Propositions qui demandaient de la logique

**Dossier Drive disparu (P1-10) : fait**
- « Choisir un autre dossier » garde la liste et change son arrivée (`UploadQueue.retarget`). « Vider la file » reste disponible.
- Un fichier commencé repart de zéro. Un fichier arrivé reste dans l'ancien dossier, compté, jamais renvoyé.
- Dossier de l'année perdu : l'appli mène d'abord au choix de Google, et les sauvegardes suivantes vont dans le nouveau.
- Images : `envoi-dossier-perdu-1` à `-3`, `envoi-autre-dossier-1` à `-5` (à produire avec les essais d'écran).

**Annuler un retrait de la file : fait**
- « Annuler » reste une dizaine de secondes et remet la ligne à sa place, avec son avancement (`UploadQueue.restore`).
- Le retrait est enregistré tout de suite : pendant le délai, le fichier ne compte nulle part. Onglet quitté, appli fermée ou
  second retrait : il est acquis.
- Images : `envoi-retrait-1-annuler`, `envoi-retrait-2-annule` (à produire avec les essais d'écran).

**Boutons dans les notifications : fait pour l'envoi**
- « Mettre en pause » pendant l'envoi, « Reprendre » en pause, sans ouvrir l'appli (`SendOrderReceiver`).
- L'ordre regarde l'état réel : plus rien à envoyer, déjà repris ou arrêté pour une autre raison, il ne change rien.
- Appli fermée, Android peut refuser la reprise. La pause reste alors, et la notification dit d'ouvrir l'appli. À essayer (R24).
- Pas de bouton pour la copie vers le SSD. Elle n'a pas de pause : l'arrêter la laisse incomplète, carte à garder. Un appui par
  erreur, téléphone en poche, ferait croire la carte copiée. Et la reprise doit revoir la carte et le SSD, dans l'appli.

## Le concept tient-il ?

Oui : une réponse en grand, un geste en bas, des supports nommés. Le parcours du dossier disparu a été refait depuis.

## Les images

23 paires, mêmes noms, dans `captures-design/avant/` et `captures-design/apres/` : les noms en gras du tableau, et
`etat-fichiers-ssd`. Le seul compte visible, `essai@example.org`, est fictif.

« Desktop » n'existe pas pour cette appli. À la place : téléphone couché (`paysage-*`, `premier-paysage-*`) et grande
largeur (`etat-large-*`). Le calendrier apparaît en anglais dans les images : la langue du simulateur, pas celle de l'appli.

**Jamais vérifié** : téléphone réel, TalkBack, fluidité, vrai Drive. Notifications et alerte batterie : textes testés, sans image.

## Passe règles d'interface

Règles de `REGLES-INTERFACE.md` (R1 à R15), appliquées le 30 décembre 2026 après la passe impeccable. Ordre en cas de
conflit : le cahier des charges et les demandes de Julok, puis `DESIGN.md`, puis impeccable, puis ces règles.
Images : `captures-design/apres-regles/`, à comparer avec `avant/` et `apres/`.

### Avant de coder : trois lignes par écran

| Écran | Ce qui compte le plus | Ce qui va ensemble | Ce qui peut attendre |
|---|---|---|---|
| Carte, accueil | La carte peut-elle être formatée ? | Le bilan et la carte branchée ; les trois supports ; la dernière sauvegarde | Les autres cartes, la vitesse |
| Carte analysée | Combien de fichiers partent, et dans quel dossier | Date, animal et lieu ; appareil et prénoms récents ; réglages d'envoi | L'ordre de copie |
| Sauvegarde en cours | Où elle en est, et peut-on partir | Pourcentage, temps, barre et compte ; consigne et ce qui rassure | Nom du dossier, vitesse |
| Rien de nouveau | Manque-t-il la copie dans Drive ? | Bilan et compte lu ; intervention et réseau | Le détail du compte |
| Envoi, la file | Où en est l'envoi, et ce qui l'arrête | Pourcentage et compte ; une cause d'échec, son conseil et ses fichiers | Fichiers en attente ou arrivés, vitesse, vider la file |
| Choix des fichiers | Quels dossiers partent | Chemin et consigne ; case, nom et taille | Le détail des fichiers |
| Où l'envoyer ? | Le dossier d'arrivée et ce qui y sera créé | Créer un dossier ; dossiers existants ; phrase et bouton du bas | Données mobiles, dossiers moins probables |
| Fichiers | Ce fichier est-il partout où il devrait être ? | Nom, trois voyants et taille | L'explication des voyants, la légende |
| Historique | Ce travail a-t-il réussi ? | Intervention, résultat et heure | Explication, vitesse, journal |
| Réglages | Ce qui est branché ou connecté | Un titre par support ; notifications ; batterie | Les essais techniques |
| Essais techniques | Ce qui manque pour lancer | Choix de l'essai, puis ses étapes | Mesures et courbe |
| Fenêtres | Ce qu'on perd | Les deux réponses, de même taille | Rien |

### Constats, corrections, preuves

| Constat (règle) | Correction | Preuve |
|---|---|---|
| P1 Rubriques encadrées comme des objets (R1, R2) | Plus de cadre : titre et espace | `reglages`, `carte-7-bilan`, `carte-2-analysee` |
| P1 Une boîte par fichier, dossier ou travail (R2) | Filets entre les lignes | `fichiers-2-voyants`, `raccord-14-historique` |
| P1 Fond et trait à la fois (R1) | Ligne choisie : fond seul. Information neutre : fond seul | `etat-fichiers-ssd`, `raccord-10-depart-avertissement` |
| P1 Boutons de 64 et 56 dp dans un même groupe, largeurs inégales dans les fenêtres (R8) | 60 dp partout, moitié-moitié dans les fenêtres, empilés en grande police | `carte-6-interrompue`, `dur-abandon` |
| P1 Tout l'écran clignote au changement d'onglet, aucun sens au retour (R15) | Bandeau fixe, contenu en fondu, glissement seulement si le niveau change | Essais automatiques ; mouvement jamais vu sur un téléphone |
| P1 La même idée deux fois : dossier ouvert dans le titre et le chemin, « SSD » puis « Disque dur », deux alertes par carte (R6) | Une fois chacune | `fichiers-3-detail`, `reglages`, `raccord-19-cartes-ouvertes` |
| P1 Dossiers à choisir et manque de vols encadrés (R1, R2) | Filets entre les lignes, fond seul pour la ligne choisie | `envoi-2-choix`, `envoi-recopier` |
| P1 « Envoi terminé, mais incomplet » sous un bandeau « Envoi incomplet » (R6) | Une fois ; la phrase qui nomme le vol reste | `envoi-recopier` |
| P2 Chemin sous la liste, avec le dossier déjà en titre (R6, R12) | En tête, sans le répéter | `envoi-2-choix` |
| P2 Compte écrit « 1 fichier sur 3 - 4,2 Go » (R6) | Points médians à l'écran ; notifications inchangées | `carte-4-en-cours`, `envoi-dix-mille` |
| P2 Bandeau de l'envoi : fond et trait (R1) | Trait seul, comme la zone du bouton | `envoi-dix-mille` |
| P2 Où finit « Dernière sauvegarde » ne se voyait plus (R1) | L'espace ne suffisait pas : un filet juste dessous, aussi en très grands caractères | `carte-7-bilan`, `double-police-1b-cartes-connues` |
| P2 Consigne « Cochez un dossier... ou appuyez sur son nom... » (R6) | Retirée : la case, la flèche et le bouton « Cochez ce qu'il faut envoyer » le disent | `envoi-2-choix` |
| P2 Bande « Annuler » : marge de 12 dp, bouton de 56 dp, bouton à côté du texte en très grands caractères (R5, R8) | Marge de la page, 60 dp, bouton sous le texte au-delà de 130 % ; un essai vérifie qu'elle ne couvre pas l'action principale | `envoi-retrait-1-annuler`, `envoi-retrait-3-police-2` |
| P2 Trois points d'un fichier à 16 dp du bord (R5) | Au bord droit | `envoi-echecs-1-haut` |
| P1 Dossier d'arrivée perdu : dix lignes d'un seul bloc, la consigne sur la carte au milieu (R6, R7) | Une ligne par idée : la cause en titre, le danger en couleur, puis la sortie. « Appuyez sur « Choisir un autre dossier » » devient « Ou choisissez un autre dossier » : le bouton est dessous | `envoi-dossier-perdu-4`, `envoi-dossier-perdu-5` |
| P1 « Vider la file » sous le bord de cet écran (R1) | Pourcentage réduit, comme pour un échec ; atteint en défilant, un essai le vérifie en clair et police doublée | `envoi-dossier-perdu-4`, `envoi-dossier-perdu-4-police-2-bas` |
| P2 Dossier de l'année perdu : deux alertes à la suite (R1) | Une seule, sur trois lignes | `envoi-autre-dossier-1-annee` |
| P2 Nom et état d'un support sur trois lignes (R6) | « SSD · Branché · 34,4 Go libres » | `etat-supports-ouverts` |
| P2 Icône à 12 ou 16 dp du texte, au milieu de trois lignes (R9) | 8 dp, sur la première ligne | `carte-1-prete`, `etat-essais-police-2` |
| P2 Interlignes de 17 à 38 sp sans rapport (R10) | Tous multiples de 4 | `Theme.kt` |
| P2 « Changer » et tailles de fichier hors du bord droit (R5) | Au bord droit, chiffres de même largeur | `carte-1-prete`, `fichiers-2-voyants` |
| P2 Une icône sur une seule rubrique des réglages (R9) | Aucune | `reglages` |
| P2 Couleur de marque écrite dans les boutons et les onglets (R13) | Rôles `primary` et `onPrimary` de la palette | `Theme.kt`, `Components.kt` |
| P2 Fenêtre « Abandonner ? » de quatre phrases (R6) | Deux phrases, les trois conséquences gardées (R7) | `dur-abandon` |
| P2 Légende « Pas présent », moins précise que le cahier des charges (R7) | « Absent alors qu'il devrait y être » | `fichiers-4-legende` |

### Les trois états, image par image

Même nom dans `avant/`, `apres/` et `apres-regles/`.

| Image | Avant | Après impeccable | Après règles |
|---|---|---|---|
| `carte-1-prete` | « Carte pas encore lue », supports sur trois lignes chacun | La raison : aucun fichier sur ce SSD (image prise une fois la carte lue) | Supports sans cadre, nom et état sur une ligne |
| `carte-2-analysee` | Résumé et choix encadrés | Conseil sur l'intervention existante | Plus de cadre, un seul fond : l'intervention choisie |
| `carte-4-en-cours` | Consigne en gris, sous le dossier | Consigne lisible, avant le dossier | « Laissez la carte et le SSD branchés. » seule en clair |
| `carte-6-interrompue` | Deux triangles, supports jusque sous le bouton | Supports repliés | Un seul triangle, « Sauvegarde interrompue » en titre |
| `carte-7-bilan` | « Carte jamais sauvegardée » | Trois fichiers à une seule copie, supports repliés | Seule la réponse est encadrée ; un filet finit la dernière sauvegarde |
| `carte-8-deux-copies` | Bouton plein pour analyser de nouveau | Bouton secondaire, contrôle de Drive daté | Comme `carte-7-bilan` |
| `dur-question-ssd` | « Oui » en bouton principal, deux alertes de même poids | Le choix prudent en premier | Boutons de même hauteur, « Se connecter » au bord droit |
| `dur-ssd-plein` | Bouton grisé | « Changer de SSD » | Résumé sans cadre |
| `envoi-abime` | Un message rouge et un vert | Un seul message orange | Icône à 8 dp, texte plus large |
| `envoi-cours-3-ssd` | « En pause » | « SSD débranché » | Bandeau sans fond, points médians |
| `envoi-dix-mille` | « Relancer » sous le premier fichier | « Relancer tous les échecs » | Points médians, trois points au bord droit |
| `envoi-echecs-1-haut` | Rien sur le formatage | « Ne pas formater la carte » en tête | Comme `envoi-dix-mille` |
| `envoi-recopier` | « Choisir quoi envoyer » | « Ouvrir l'onglet Carte » | « incomplet » dit une fois, manque sans cadre |
| `essais` | Bouton grisé sans explication | Ce qui manque est écrit | Choix sans cadre |
| `etat-fichiers-ssd` | Source originelle, stockage temporaire, définitif | Carte, Disque dur, Cloud | Choix et dossiers sur la même verticale, sans cadre |
| `etat-historique-ouvert` | Vert pour une seule copie | Neutre, rangé par jour | Plus de cadre |
| `premier-1-carte` | Trois supports, sans explication | « Pour commencer » | « À choisir » retiré : le bouton le dit |
| `premier-2-envoi` | Une phrase | Un titre et un signe | Inchangé |
| `raccord-1-autre-carte` | Supports entre le bilan et la suite | Supports repliés, « Au dernier contrôle » | Dernière sauvegarde sans cadre, finie par un filet |
| `raccord-9-rien-deux-copies` | Titre en capitales étroites | Titre en minuscules, contrôle de Drive daté | Compte rendu sans cadre |
| `raccord-10-depart-avertissement` | Orange pour « Vous pouvez partir » | Neutre, « sans envoi pour l'instant » | Information neutre sans trait |
| `raccord-16-police-2` | La raison pousse tout le reste hors de l'écran | Texte raccourci | Interlignes réguliers |
| `reglages` | Trois rubriques, dont « Autres » | Notifications ajoutées | Sans cadre, « Disque dur » et « Cloud » en titres |

Ajoutées dans `apres-regles/` : détail et légende des fichiers, historique, cartes connues, fenêtre « Abandonner ? »,
choix des fichiers, dossier d'arrivée, retrait annulable, thème clair, très grands caractères, téléphone couché et
grande largeur.

### L'exercice du retrait

**Retiré, sans manque** : cadres des rubriques, traits des lignes au repos, filet sous le nom de l'intervention, titre
« Autres », mot « Emplacement », « À choisir » à côté de « Choisir », « Pas encore connecté » à côté de « Se connecter »,
triangle de « Sauvegarde interrompue », deuxième alerte par carte.

**Fait en images**, trois variantes complètes comparées à l'écran normal : sans filets, sans traits, sans fonds.
Elles ont fait retirer de plus les filets entre les trois supports (l'icône et l'espace suffisent) et le fond de la
zone du bouton fixe (son trait suffit).

**Remis, car leur absence gêne**

| Élément | Sans lui |
|---|---|
| Filets entre cartes connues, fichiers, travaux | Les blocs se touchent dès qu'une ligne a trois phrases ou s'ouvre |
| Trait au-dessus du bouton fixe | Le texte qui défile semble coupé au milieu |
| Contour des puces | « Vidéos » ne ressemble plus à quelque chose qui se touche |
| Fond de la ligne choisie | Le rond plein suffit de près, moins à bout de bras |
| Trait des alertes | Rien ne manque dans l'image. Gardé par prudence pour le plein soleil, qu'aucune image ne montre |

**Voulu** : le fond d'une ligne choisie déborde de 12 dp de la colonne, des deux côtés. Ramené dans la colonne, il
décalerait le rond, la case et le texte de 12 dp par rapport au reste de la page (R5), et le texte bougerait à chaque
choix.

### Règles non respectées, et pourquoi

| Règle | Écart | Raison |
|---|---|---|
| R1 un seul signal | Messages d'alerte : fond, trait et signe | `DESIGN.md` passe avant. Le trait seul ou le fond seul se lisent dans l'image ; à trancher au soleil, sur le téléphone |
| R1 un seul signal | Puces choisies : fond, trait et coche | Choix multiple avec des gants : la coche seule se voit mal |
| R4 rayons imbriqués | Fenêtre à 16 dp autour de boutons à 10 dp | La règle donnerait 34 dp, étranger aux formes de la charte ; à 24 dp de distance, l'écart ne se voit pas |
| R5 une seule verticale | Boutons au texte centré, temps restant à droite du pourcentage | Usage d'Android ; en grande police, le temps passe à gauche, dessous |
| R6 bouton de 1 à 3 mots | « C'est le SSD, écrire dessus », « Changer de compte ou de dossier », « Envoyer 3 fichiers vers Drive », « Choisir le dossier de l'année », « Autoriser les données mobiles » | R7 : le mot retiré changerait la conséquence ou l'objet |
| R6 titre de 2 à 6 mots | « Fichiers », « Historique » | Nom exact de l'onglet |
| R6 aide d'une ligne | « Lu sur la carte... Comparez avec l'appareil », consignes pendant la copie | R7 : consignes de sécurité |
| R6 aide d'une ligne | Alerte du dossier d'arrivée perdu : jusqu'à dix lignes avec le titre | R7 : la cause, le danger pour la carte et les deux façons d'en sortir sont tous nécessaires |
| R6 bouton de 1 à 3 mots | « Choisir un autre dossier », « Choisir quoi envoyer », « Cochez ce qu'il faut envoyer » | Plus courts, ils ne diraient plus quoi choisir |
| R8 marge pour les traductions | Non mesurée | Appli en français seulement ; la police doublée joue le même rôle |
| R10 photo et texte | Sans objet | Aucune photo de personne |
| R12 cible de 44 | Dépassée : 56 dp au moins | Le cahier des charges passe avant |
| R13 noms `color-[élément]-[priorité]-[état]` | Noms de rôle (`primary`, `outline`, `success`) gardés | Tous les écrans et la branche du lot 5 à renommer d'un coup, sans rien changer à l'écran. Plan : après la fusion du lot 5, un seul commit, par renommage automatique |
| R13 jamais un primitif | Notification et étiquettes de la courbe | Hors du thème Compose : Android et le dessin veulent une valeur directe |
| R14 dégradés | Sans objet | Aucun dégradé |
| R15 un même objet se transforme | Le bilan ne se transforme pas : il est remplacé | Deux verdicts ne doivent jamais se mélanger |

### Écrans du lot 5

Alignés sur les mêmes règles, le 30 décembre 2026. Images : `DeskScreensTest` et `HistoryScreensTest`, avec `ESAM_CAPTURES`.

| Constat (règle) | Correction | Preuve |
|---|---|---|
| Ranger dans Drive : une boîte par fichier et par dossier (R2) | Filets entre les lignes, fichier coché sur fond seul | `rangement-2-dossier`, `rangement-3-fichier-coche` |
| Tailles de fichier et cases sur des verticales différentes (R5, R9) | Tailles au bord droit, icône ou case à 8 dp du nom, même en police doublée | `rangement-2-dossier-police-200` |
| Comparaison : un panneau par rubrique (R1) | Titre, espace et filets ; précisions sur une ligne | `historique-3-comparaison` |
| Fenêtre « Mettre à la corbeille ? » de trois phrases (R6) | Deux phrases, avec les 30 jours, le retour impossible par l'appli et « Ne pas formater » (R7) | `rangement-5-corbeille` |
| Appareil écrit deux fois dans le détail de l'historique (R6) | Une fois, sous le nom de l'intervention | Lecture du code |
| Aucun sens entre un dossier et le suivant (R15) | Glissement selon la profondeur | Mouvement jamais vu sur un téléphone |

Gardé malgré R6 : « Ajouter un dossier existant » en quatre mots, car « existant » le distingue de « Nouveau dossier ».
