# Documentation ESAM Sauvegarde

Ce dossier rassemble la documentation d'usage et de recette. La documentation
technique pour le développement est dans [`CLAUDE.md`](../CLAUDE.md) à la racine.

## Documents

- [`etape-0-tests-manuels.md`](etape-0-tests-manuels.md) : protocole de l'étape 0
  sur le S24 Ultra avec la page de test (`/test/`), critères de réussite et
  d'arrêt, grille de résultats à remplir.
- [`lot-1-tests-manuels.md`](lot-1-tests-manuels.md) : tests du MVP (lots 1 et 2) sur
  le téléphone, à faire avant tout usage réel.
- [`android-essais-telephone.md`](android-essais-telephone.md) : appli Android, **point d'entrée des essais** sur
  le téléphone, par priorité.
- [`android-fiche-usage.md`](android-fiche-usage.md) : appli Android, les gestes sur le terrain, une page.
- [`android-etat-du-cahier-des-charges.md`](android-etat-du-cahier-des-charges.md) : appli Android, exigence par
  exigence, et risques connus.
- [`android-lot-1-essais.md`](android-lot-1-essais.md) : appli Android native, installation, réglage
  Google et essais B (SSD) et A (Drive).
- [`android-lots-2-3-4-essais.md`](android-lots-2-3-4-essais.md) : appli Android, sauvegarde d'une carte
  entière, envoi de dossiers, enchaînement des deux et onglet Fichiers.
- [`android-lot-5-essais.md`](android-lot-5-essais.md) : appli Android, rangement dans Drive, batterie et
  comparaison des vitesses.
- [`android-diffusion-google-play.md`](android-diffusion-google-play.md) : installer l'appli Android par Google Play
  ou par fichier, ce qui change en 2027.
- [`fiche-usage.md`](fiche-usage.md) : appli web, les gestes sur le terrain, une page.

## Ce qu'on y met

- **Tests manuels par lot**, à faire sur le Samsung S24 Ultra avec le hub, le
  lecteur de cartes et le SSD. Un fichier par étape ou par lot, par exemple
  `etape-0-tests-manuels.md`, `lot-1-tests-manuels.md`. Chaque test indique :
  le matériel branché, les gestes à faire, le résultat attendu (critère de
  réussite), et une case pour noter le résultat obtenu et la date.
- **Fiche d'usage** (`fiche-usage.md`) : une page, pour Julien sur le terrain.
  Les gestes dans l'ordre, sans jargon, avec ce qu'il faut faire en cas de
  problème. Elle doit tenir sur une page imprimée.
- **Résultats de l'étape 0** : export CSV de la page de test et conclusions
  (débits mesurés, identification des cartes, tenue des autorisations après
  rebranchement).

## Règles

- Tout en français, sans jargon technique.
- Jamais de tiret cadratin ni demi-cadratin, uniquement le tiret classique `-`
  (contrôlé par `npm run check:typo`).
