# Passe de design Android : constats, corrections, preuves

Images de test, sans carte, compte ni SSD réels. **Rien n'a été vu sur un téléphone.** « Avant » est le commit `64ab060`.
Les constats P0-1 à P2-14 viennent de `docs/android-critique-ecrans.md` (branche `claude/nuit-critique-ecrans`) ;
ceux en « N » ont été trouvés pendant cette passe.

Preuve : un nom d'image, sous `captures-design/avant/` et `captures-design/apres/` s'il est en **gras**, sinon à
produire avec `ESAM_CAPTURES=<dossier> ./gradlew :app:testDebugUnitTest` ; ou le nom d'un test.

## Tableau

| Constat | Correction | Preuve |
|---|---|---|
| P0-1 Rouge et vert l'un sous l'autre dans Envoi | Un seul bloc orange : les fichiers sont arrivés, un autre est à supprimer | **envoi-abime** |
| P0-2 « Réussi et vérifié » en vert avec une seule copie | « Copiée sur le SSD et vérifiée », neutre ; la notification dit s'il ne faut pas formater | **etat-historique-ouvert** ; test « titre de la notification de fin » |
| P0-3 « Carte jamais sauvegardée » au-dessus de sa sauvegarde | Dit que ses fichiers ne sont pas sur le SSD branché, et lequel brancher | **carte-7-bilan** ; `carte-autre-ssd` |
| P1-1 « Carte pas encore lue » ressemble à un verdict | « Lecture de la carte en cours. » avec un signe d'attente. « Ne pas formater » reste | **carte-1-prete** |
| P1-2 Le bouton plein fait écrire sur un support douteux | « Choisir un autre support » devient le bouton plein. **Écarté** : cacher « Ne pas formater » pendant la question changerait le moment d'un verdict | **dur-question-ssd** |
| P1-3 « Vous pouvez partir » en alerte | Neutre, « sans envoi pour l'instant » ; « Départ possible, envoi non garanti » si Drive n'a pas répondu | **raccord-10-depart-avertissement** |
| P1-4 Le bouton ne suit pas le conseil | « Ouvrir l'onglet Carte » en bouton plein | **envoi-recopier** |
| P1-5 « Ne pas formater » disparaît après réouverture | La phrase revient dans le bilan d'un envoi incomplet | `envoi-bilan-1-rouvert` |
| P1-6 « Tout est arrivé » : tout quoi ? | « Les fichiers de cette liste », et renvoi vers l'onglet Carte avant de formater | test « bilan de fin, vols incomplets nommes en entier » |
| P1-7 Il manque une copie, seul « Fermer » est proposé | « Se connecter à Drive » ou « Ouvrir l'onglet Envoi » | `dur-deja-sauvegardee` |
| P1-8 « Puis relancez » sans bouton de ce nom | Le texte nomme le bouton « Analyser la carte », ou dit « reprenez » | `dur-incomplete` |
| P1-9 SSD plein, bouton éteint sans raison | « Pas assez de place sur le SSD » et « Changer de SSD » | **dur-ssd-plein** |
| P1-10 Dossier Drive disparu | **Textes seulement** : la suite est dite, et « Vider la file » n'efface aucun fichier. Refonte décrite plus bas | `envoi-dossier-perdu-1` |
| P1-11 Coches vertes sans relecture | Vert seulement si la carte et le SSD branchés le confirment ; sinon « Au dernier contrôle » | **raccord-1-autre-carte**, **carte-8-deux-copies** |
| P2-1 Trois noms de plus pour les supports | **Écarté** : fixé par le cahier des charges | - |
| P2-2 Bouton plein alors que tout est fini | Contour, « Analyser de nouveau » | **carte-8-deux-copies** |
| P2-3 La ligne Drive ne se touche pas | Elle ouvre l'onglet Envoi | **premier-1-carte** |
| P2-4 « 5678-EF00 » incompréhensible | « sans nom (5678-EF00) » | **raccord-1-autre-carte** |
| P2-5 Dossier du même jour peu visible | Phrase avant le choix | **carte-2-analysee** |
| P2-6 « Comparez avec l'appareil » en gris | Couleur du texte principal | **carte-2-analysee** |
| P2-7 « En pause » pour un SSD débranché | « SSD débranché » | **envoi-cours-3-ssd** |
| P2-8 Bouton commun après toutes les causes | « Relancer tous les échecs » en tête | `envoi-dix-mille` |
| P2-9 Guillemet seul, « Vider la file » décalé | Même bord gauche, noms coupés après un tiret bas | **envoi-abime** |
| P2-10 Croix rouge avant toute sauvegarde | **Écarté** : fixé par le cahier des charges | - |
| P2-11 Choix du support dans les sous-dossiers | Caché dans un sous-dossier | `fichiers-2-voyants` |
| P2-12 Essais techniques | A avant B, une phrase par essai, un bouton plein, raison sous un bouton éteint | **essais** |
| P2-13 Rien sur les notifications ni la batterie | Section Notifications. **Batterie non faite** | **reglages** ; `reglages-notifications-coupees` |
| P2-14 « Historique » près du bord | Libellés réduits. **Partiel** : reste juste en police doublée | **carte-1-prete** |
| Audit : chaque alerte s'annonce | Seuls les réponses, lectures et échecs s'annoncent. **Jamais écouté avec TalkBack** | `Notice`, `Components.kt` |
| Audit : police du bandeau plafonnée | **Gardé** : elle se couperait | `double-police-1-bilan` |
| Audit : couleurs des courbes hors thème | Placées dans `Theme.kt` | `dur-courbe` |
| N1 **Le bilan d'un envoi fini avec des échecs restait caché au-dessus de l'écran**, « Ne pas formater » compris | La liste montre ce qui arrive en haut, sauf si l'on a déjà fait défiler | test « envoi fini avec des echecs », en échec sans la correction |
| N2 Saisies perdues en changeant d'onglet | Gardées, jamais d'une analyse à l'autre | test « saisies gardees », en échec sans la correction |
| N3 Un son est promis même notifications coupées | L'appli le dit et mène au réglage | `copie-notifications-coupees` |
| N4 Premier lancement sans consigne | Chaque onglet vide dit quoi faire | **premier-1-carte**, **premier-2-envoi** |
| N5 Échec de Drive en jargon, le bon geste en dernier | « Vérifiez le réseau, puis réessayez », le code à la fin | `etat-fichiers-drive` |
| N6 Calendrier trop haut, téléphone couché | La date s'écrit au clavier | `calendrier-paysage` |
| N7 Historique sans repère de jour | Rangé par jour | **etat-historique-ouvert** |

## Paires à montrer

premier-1-carte, premier-2-envoi, carte-1-prete, carte-2-analysee, carte-4-en-cours, carte-7-bilan,
carte-8-deux-copies, raccord-1-autre-carte, raccord-9-rien-deux-copies, raccord-10-depart-avertissement,
dur-question-ssd, dur-ssd-plein, envoi-abime, envoi-echecs-1-haut, envoi-recopier, envoi-cours-3-ssd,
etat-fichiers-ssd, etat-historique-ouvert, reglages, essais.

« Desktop » n'existe pas pour cette appli. À la place : téléphone couché (`paysage-*`, `premier-paysage-*`) et
grande largeur (`etat-large-*`).

## Le concept tient-il ?

Oui : une réponse en grand, un geste en bas, des supports nommés. Un raffinement suffit, sauf pour un parcours.

**Refonte proposée, non codée : le dossier Drive disparu (P1-10).** Aujourd'hui, il faut vider la file et tout choisir
de nouveau. Proposé : un bouton « Choisir un autre dossier » qui garde la liste et change seulement son arrivée.
Pour l'utilisateur : un choix au lieu de quatre étapes. Coût : une opération de plus dans la file d'envoi
(`UploadQueue`), avec ses tests, notamment pour un fichier déjà commencé dans l'ancien dossier. C'est de la logique,
donc à décider à part.
