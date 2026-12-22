# Lots 1 et 2 (MVP) - Tests manuels sur le S24 Ultra

L'appli a été essayée dans Chromium sur ordinateur avec des dossiers simulés. **Rien
n'a encore été vérifié sur le téléphone avec une vraie carte et le vrai SSD** : c'est
l'objet de cette page. Avant ces tests, ne pas compter sur l'appli en intervention.

Matériel : voir les prérequis de [`etape-0-tests-manuels.md`](etape-0-tests-manuels.md).
Utiliser une carte dont les médias sont déjà copiés ailleurs.

| N° | Gestes | Réussite si | Résultat, date |
|---|---|---|---|
| 1 | Choisir la **carte** quand l'appli demande le SSD | Refus, rien d'écrit sur la carte | |
| 2 | Choisir le SSD, puis le SSD encore à la place de la carte | Refus clair | |
| 3 | Sauvegarder une petite carte (photos seulement) | « Sauvegarde terminée », même nombre de fichiers dans l'explorateur du téléphone, les photos s'ouvrent | |
| 4 | **Sauvegarder une carte du M30T avec une vidéo de plus de 1 Go** | « Sauvegarde terminée ». Noter si la vidéo est entière ou en morceaux, et la durée | |
| 5 | Si des morceaux : les recoller sur l'ordinateur selon le LISEZ-MOI | La vidéo se lit jusqu'au bout, même taille que sur la carte | |
| 6 | Relancer la même carte | « Rien de nouveau » en quelques secondes | |
| 7 | Effacer un fichier du SSD, relancer la même carte | L'appli propose de copier 1 fichier | |
| 8 | Débrancher le SSD pendant une copie, rebrancher, relancer | Message clair, puis « Sauvegarde terminée », aucun fichier vide sur le SSD | |
| 9 | Même chose en débranchant la carte | Idem | |
| 10 | « Arrêter » pendant une copie, puis « Relancer » | Reprise sans recopier les fichiers terminés | |
| 11 | Éteindre l'écran ou changer d'appli pendant une copie, revenir | Noter si la copie a continué, repris ou échoué | |
| 12 | Mode avion, fermer Chrome, rouvrir l'appli | L'appli s'ouvre et sauvegarde | |

À envoyer après le test 4 : le fichier du dossier `ESAM/_systeme/journaux/` du SSD. Il
donne les limites d'écriture trouvées (`writing`) et le détail de chaque échec.
