# Règles d'interface

> Règles de Julok, données le 30 décembre 2026, recopiées telles quelles ci-dessous.
> À lire avant toute modification d'un écran, avec `DESIGN.md` et `PRODUCT.md`.
> Elles valent pour toute session de travail sur ce dépôt, pas seulement pour une passe.

Complètent le skill impeccable. En cas de conflit : mon brief, puis le design system du projet, puis impeccable, puis cette liste.

## Avant de coder

Dis en 3 lignes : ce qui compte le plus, ce qui va ensemble, ce qui peut attendre. Réutilise les tokens et composants existants. Ne touche pas à ce qui n'est pas demandé.

## Structure

1. **Séparer par l'espace, encadrer en dernier recours.** Dans l'ordre, s'arrêter au premier qui suffit : espace → titre de groupe → filet fin → fond teinté → bordure. Un seul de ces signaux par séparation.
2. **Un seul niveau de boîte.** Pas de carte dans une carte. Une carte = un objet autonome (cliquable, déplaçable, répété), pas une section de page. Listes et tableaux : filets horizontaux ou espace seul. Pas de barre colorée sur un seul côté.
3. **Bordures à garder** (contraste 3:1 minimum) : champs, focus, sélection, bouton secondaire en contour.
4. **Rayons imbriqués** : extérieur = intérieur + padding (12 + 8 = 20).

## Texte

5. **Aligné à gauche**, sur une seule verticale par bloc (titre, texte, prix, libellés). Ne pas mélanger centré et gauche. Centré seulement pour un bloc court et isolé. Nombres à comparer : à droite, chiffres tabulaires.
6. **Le minimum pour comprendre et agir.** Chaque idée une seule fois. Pas de texte qui décrit l'interface. Repères : titre 2 à 6 mots, bouton 1 à 3 mots (verbe + nom), aide 1 ligne, description de carte 2 lignes, modale 2 phrases. Métadonnées sur une ligne : « Lyon · 12 mai · 3 fichiers ». Texte long : 65 à 75 caractères par ligne.
7. **Ne jamais couper** : unités, conséquence d'une action irréversible, cause d'une erreur et façon d'en sortir, consignes de sécurité, information nécessaire pour agir.

## Composants

8. **Boutons d'un même groupe : même largeur**, calée sur le libellé le plus long (colonnes 1fr côte à côte, pleine largeur empilés), même hauteur. Jamais de width fixe en px ; 30 à 40 % de marge pour les traductions. Hiérarchie par le style, pas par la taille ; un seul primaire. Exceptions : icône seule, liens, pastilles.
9. **Icône + texte** : icône de la taille de l'interligne (20 px → 20 × 20), 8 px d'écart, icônes sur une même verticale. Sur toutes les lignes ou aucune.
10. **Avatar + texte** : interlignes multiples de 4, hauteur = somme des interlignes voisins (24 + 20 = 44).
11. **Choix dans un formulaire** : peu d'options → boutons radio ; choix multiple court → pastilles ; liste déroulante seulement si la liste est longue.
12. **Zones tactiles** : 44 × 44 px minimum, même si le visuel est plus petit.

## Couleur et mouvement

13. **Tokens** : `color-[élément]-[priorité]-[état]`, ex. `color-bg-fill-primary-hover`. Les composants utilisent les tokens sémantiques, jamais un hex ni un primitif.
14. **Dégradés** : teinte constante, 4 étapes (lumière, maintien, atténuation, ancrage sombre). Jamais sur du texte.
15. **Transitions** : contenu seul → la structure reste fixe ; changement de niveau → glissement directionnel ; même objet → il se transforme. Prévoir `prefers-reduced-motion`.

## Avant de livrer

Regarde le rendu réel, en mobile et en large. Retire un par un chaque texte, bordure et fond : ne remets que ceux dont l'absence gêne. Liste les règles non respectées, avec la raison.

## Méthode, pour toute amélioration UI/UX avec impeccable

Règles de Julok du même jour, telles quelles :

- Une critique ou un audit n'est jamais le livrable final.
- Lis reference/operate.md et reference/craft-floor.md avant de modifier une interface applicative.
- Transforme chaque constat P0, P1 et P2 en tâche, garde la liste dans la session, puis applique les corrections.
- Traite d'abord le parcours et la hiérarchie, ensuite les états (vide, chargement, erreur), enfin le visuel.
- Vérifie le rendu mobile et desktop par capture.
- Termine par polish, puis un tableau : constat / correction / preuve.
- Si le concept est mauvais, dis-le et propose une refonte.

## Lecture pour l'appli Android

Note de rédaction, qui n'est pas de Julok : les règles sont écrites avec le vocabulaire du web.
Dans `android/`, lire « px » comme « dp » (« sp » pour le texte), « 1fr » comme un poids égal dans une
rangée, « hover » comme l'état appuyé, et `prefers-reduced-motion` comme le réglage Android
« Supprimer les animations ». La règle des boutons de 56 dp du cahier des charges passe avant les 44 de
la règle 12, puisque le brief passe en premier.
