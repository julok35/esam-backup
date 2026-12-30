# Product

<!-- impeccable:product-schema 1 -->

Contexte produit durable de l'appli Android ESAM Sauvegarde, pour les revues et les évolutions de l'interface. Tout est tiré de `CAHIER-DES-CHARGES.md`, du dépôt et des demandes de Julien ; ce qui n'y est pas établi porte la mention « à confirmer par Julien ». Les règles visuelles sont dans `DESIGN.md`. L'appli web du même dépôt reste en place sans évolution : ce document ne la concerne pas.

## Platform

android

## Users

- **Julien, pilote drone bénévole de l'ESAM** (seul utilisateur de la V1) : il rentre d'un secours avec des cartes pleines et veut savoir ses rushs en sécurité.
- **D'autres bénévoles de l'ESAM, plus tard** : rien de propre à Julien n'est en dur, et chaque texte se comprend sans explication.

Situation d'usage : en fin d'intervention, dehors ou dans la voiture à l'arrêt, un Galaxy S24 Ultra relié à un hub avec la carte, le SSD et la recharge. Une seule main libre, fatigue, froid, plein soleil ou nuit. Le port de gants est à confirmer par Julien ; l'interface le suppose. Ensuite, plus aucun geste : téléphone verrouillé pendant le trajet, bilan à l'arrivée.

## Product Purpose

Copier une carte mémoire sur le SSD, vérifier chaque copie, puis envoyer les fichiers vers le Drive de l'ESAM, sans surveillance et sans fichier perdu. Réussir, c'est saisir l'intervention une seule fois à l'arrêt, ne plus toucher au téléphone, et trouver à l'arrivée un bilan auquel on peut se fier pour décider de formater la carte ou non.

## Positioning

D'après le cahier des charges : l'appli dit combien de copies vérifiées existent, là où une copie à la main ou l'appli Google Drive ne prouvent rien. L'empreinte de chaque fichier est comparée après relecture sur le SSD, puis avec celle que Drive renvoie. Les fichiers vont directement du téléphone à Google, sans serveur intermédiaire.

## Operating Context

- Quatre onglets : Carte (sauvegarder), Envoi (file vers Drive), Fichiers (contenu et voyants des trois supports), Historique. Réglages par la roue dentée du bandeau.
- Parcours principal : brancher, analyser la carte, nommer l'intervention, démarrer, verrouiller.
- Copie et envoi durent de quelques minutes à plusieurs heures et continuent écran éteint. Un support débranché met en pause ; rebranché, le travail reprend.
- Volume habituel : plusieurs dizaines de Go par intervention, fichiers de plusieurs Go.
- Suite logique : les rushs sauvegardés sont ensuite montés avec esam-rush.

## Capabilities and Constraints

- Interface, messages et documentation en français, sans jargon.
- Carte source en lecture seule, sans exception. SSD en ajout seulement. Aucune suppression définitive dans Drive.
- L'appli ne formate jamais une carte : elle dit seulement si c'est possible.
- Un écran n'affirme rien que le moteur n'a pas prouvé. « Vérifié » veut dire empreinte comparée ; « deux copies » veut dire SSD et Drive, toutes deux vérifiées.
- L'appli ne voit dans Drive que ce qu'elle a créé ou ce qui lui a été désigné.
- Vocabulaire établi : intervention, rushs, carte, SSD, Drive, appareil, file d'envoi ; les trois supports se nomment Carte, Disque dur, Cloud dans les listes et les voyants (décision de Julien, 30 décembre 2026).
- Android 14 au minimum, Kotlin, Jetpack Compose, Material 3.

À décider :

- Le nom de l'intervention dans les titres de l'historique : le moteur ne donne aujourd'hui que « Sauvegarde de la carte ».
- L'usage par d'autres bénévoles, et donc la taille minimale de téléphone à garantir (à confirmer par Julien).

## Brand Commitments

- Nom : ESAM Sauvegarde. ESAM veut dire Équipe de Secours Animalier en Montagne.
- Même charte que esam-gps, esam-flights-debrief, esam-rush et esam-picture : logo rond, bandeau bleu glacier (bleu nuit en thème sombre), Anton et Montserrat, noir, blanc, glacier, jaune et rouge.
- Tiret simple uniquement, dans l'interface comme dans les textes.

## Evidence on Hand

- Premiers essais sur le S24 Ultra notés dans `docs/android-lot-1-essais.md`, en partie faits ; ceux des lots 2 à 4 restent à faire.
- `ScreensTest` et `FilesTest` donnent une image de chaque écran avec des supports simulés. Elles ne disent rien du plein soleil, des gants ni de la vitesse réelle.
- Aucune étude d'usage, aucun témoignage ni aucune mesure de temps gagné n'existe : ne pas en inventer.

## Product Principles

1. **La sécurité de la carte passe avant tout.** La réponse à « puis-je la formater ? » est la première chose lue au bilan. Au moindre doute, la réponse est non.
2. **Ne rien affirmer sans preuve.** Mieux vaut « présence inconnue » qu'une coche rassurante.
3. **Une seule action principale, toujours au même endroit.** En bas de l'écran, sous le pouce, et le bouton dit lui-même ce qui manque.
4. **Dire quoi faire, pas ce qui a échoué en interne.** Tout message d'erreur finit par un geste possible.
5. **Lancer, puis oublier.** Aucune fenêtre bloquante pendant un travail ; un son seulement à la fin ou si une action est indispensable.

## Accessibility & Inclusion

Aucun besoin particulier signalé (à confirmer par Julien). Imposé par la situation d'usage : boutons d'au moins 56 dp et jamais sous 48 dp, textes d'au moins 16 sp hors légendes, contraste d'au moins 4,5 pour les textes, une icône et un mot avec toute couleur, police du système jusqu'à 2 fois sa taille, téléphone couché, TalkBack. `ScreensTest` contrôle la taille et le nom de chaque élément à toucher.
