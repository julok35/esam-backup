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

## Propositions qui demandent de la logique, non codées

**Dossier Drive disparu (P1-10) : fait**
- « Choisir un autre dossier » garde la liste et change son arrivée (`UploadQueue.retarget`). « Vider la file » reste disponible.
- Un fichier commencé repart de zéro. Un fichier arrivé reste dans l'ancien dossier, compté, jamais renvoyé.
- Dossier de l'année perdu : l'appli mène d'abord au choix de Google, et les sauvegardes suivantes vont dans le nouveau.
- Images : `envoi-dossier-perdu-1` à `-3`, `envoi-autre-dossier-1` à `-5` (à produire avec les essais d'écran).

**Annuler un retrait de la file**
- Aujourd'hui : « Retiré de la file » sans retour ; le fichier reste sur le SSD.
- Il faudrait : garder la ligne retirée quelques secondes et la remettre à sa place.
- Coût : la file doit savoir réinsérer une ligne avec son avancement, sans doublon dans Drive.

**Boutons dans les notifications**
- Aujourd'hui : un appui ouvre l'appli, où se trouve le geste.
- Il faudrait : « Reprendre » ou « Mettre en pause » sans ouvrir l'appli. Jamais une confirmation sur le SSD.
- Coût : recevoir l'ordre appli fermée, et vérifier l'état avant d'agir. À essayer sur le téléphone.

## Le concept tient-il ?

Oui : une réponse en grand, un geste en bas, des supports nommés. Le parcours du dossier disparu a été refait depuis.

## Les images

23 paires, mêmes noms, dans `captures-design/avant/` et `captures-design/apres/` : les noms en gras du tableau, et
`etat-fichiers-ssd`. Le seul compte visible, `essai@example.org`, est fictif.

« Desktop » n'existe pas pour cette appli. À la place : téléphone couché (`paysage-*`, `premier-paysage-*`) et grande
largeur (`etat-large-*`). Le calendrier apparaît en anglais dans les images : la langue du simulateur, pas celle de l'appli.

**Jamais vérifié** : téléphone réel, TalkBack, fluidité, vrai Drive. Notifications et alerte batterie : textes testés, sans image.
