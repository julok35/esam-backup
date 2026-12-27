# ESAM Sauvegarde, appli Android

Lot 1 du [cahier des charges](../CAHIER-DES-CHARGES.md) : deux essais de faisabilité. Procédure d'essai :
[`docs/android-lot-1-essais.md`](../docs/android-lot-1-essais.md).

| Dossier | Contenu |
|---|---|
| `core/` | Logique sans Android, testée en JVM : `storage` (contrats), `copy` (copie et relecture), `drive` (client et envoi avec reprise), `metrics` (vitesse), `journal` |
| `app/copy` | Essai B : accès à la carte (lecture seule) et au SSD (ajout seulement), service `dataSync` |
| `app/drive` | Essai A : autorisation Google, transfert lancé par l'utilisateur |
| `app/run`, `app/ui` | Essai en cours, notifications, état du téléphone, écrans |

Les règles de sécurité sont portées par les types de `core/storage/Storage.kt` : la carte n'a aucune
méthode d'écriture, le SSD ne sait que créer du neuf, seul un fichier tout juste créé peut être abandonné.

## Compiler

Java 21 et le SDK Android (`platforms;android-37.1`, `build-tools;37.0.0`), avec `ANDROID_HOME` défini.

```
./gradlew :core:test :app:assembleDebug :app:lintDebug
```

Version signée : `ESAM_KEYSTORE_PROPERTIES=<fichier hors du dépôt> ./gradlew :app:assembleRelease`. Ce fichier
donne `storeFile`, `storePassword`, `keyAlias` et `keyPassword`. **Jamais de clé ni de mot de passe dans le
dépôt, qui est public.**

## Choix du lot 1

- Pas de Room ni de DataStore : un seul transfert à la fois, dont l'état tient dans un petit fichier privé.
  La file d'attente en base arrive au lot 2.
- La copie porte un nom provisoire `.esam-partiel` jusqu'à la fin de la relecture : un fichier coupé net ne
  peut pas passer pour une vidéo complète.
- La relecture demande au système de contourner sa mémoire (`O_DIRECT`), et surtout compte les octets venus
  du support (`/proc/thread-self/io`). Sans cette preuve, l'appli n'annonce pas de réussite.
