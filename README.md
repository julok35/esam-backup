# ESAM Sauvegarde

Appli web de sauvegarde des médias terrain de l'ESAM (Equipe de Secours Animalier
en Montagne). En fin d'intervention, elle copie les cartes mémoire (drone, caméras,
téléphones) sur un SSD branché au téléphone, vérifie chaque copie par empreinte et
range les fichiers par intervention. Elle fonctionne dans Chrome sur Android, sans
installation, et hors réseau.

Adresse : https://julok35.github.io/esam-backup/

> **MVP à valider.** L'appli copie et vérifie une carte entière, mais n'a pas encore été
> essayée sur le téléphone avec le vrai matériel : faire d'abord
> [les tests manuels](docs/lot-1-tests-manuels.md). Gestes sur le terrain :
> [fiche d'usage](docs/fiche-usage.md).

## Appli Android

Une appli Android native est en cours dans [`android/`](android/README.md) : sauvegarde de la carte vers le SSD
et envoi vers Google Drive. **Elle n'est pas encore validée sur le téléphone** : voir la
[fiche d'essais](docs/android-essais-telephone.md) et la [fiche d'usage](docs/android-fiche-usage.md). L'appli web
ci-dessus reste en place sans évolution.

## Développement

```sh
npm install
npm run dev
npm test
```

Avant de pousser : `npm run check` (types et typographie) et `npm run build`.

- Architecture, règles de nommage et conventions : [`CLAUDE.md`](CLAUDE.md)
- Tests manuels et fiche d'usage : [`docs/`](docs/)

## Licence

MIT, voir [`LICENSE`](LICENSE).
