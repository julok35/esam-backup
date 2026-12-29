# Appli Android : installer hors de Google Play, ou par les tests internes

Rien n'est publié. Ce document sert à décider. Informations relevées dans l'aide de Google le 29/12/2026.

## Pourquoi s'en occuper

Aujourd'hui, l'appli s'installe avec un fichier APK signé. **Google met en place un contrôle de l'identité des
développeurs** : une appli dont l'auteur n'est pas enregistré ne s'installera plus normalement sur un téléphone
Android certifié, même hors de Google Play. C'est déjà le cas dans quatre pays (Brésil, Indonésie, Singapour,
Thaïlande) depuis le 30/09/2026, et Google annonce les autres pays pour 2027, sans date précise pour la France.

Un passage plus long restera possible pour les utilisateurs avertis, ou par câble depuis un ordinateur.

## Les deux voies

| | Tests internes Google Play | APK, avec un compte Android Developer Console |
|---|---|---|
| Mises à jour | Automatiques, par le Play Store | Fichier à installer à chaque fois |
| Identité vérifiée par Google | Oui | Non pour la distribution limitée, prévue pour les amateurs |
| Formulaire sur les données | Pas demandé tant que l'appli reste en tests internes | Pas demandé |
| 12 testeurs pendant 14 jours | Pas demandé pour les tests internes, seulement avant une publication pour tous | Sans objet |

**Recommandation : les tests internes**, une fois les lots 1 à 4 validés sur le téléphone. Rien ne presse avant
l'annonce d'une date pour la France.

## Point d'attention : la clé de signature

Par défaut, Google crée sa propre clé. L'appli du Play Store ne pourrait alors **pas** s'installer par-dessus
celle du téléphone, et la connexion à Drive serait refusée, car Google Cloud ne connaît que la clé d'essai.

Au moment de créer l'appli dans Play Console, choisir plutôt de **changer la clé de signature**, puis d'envoyer la
clé d'essai existante avec l'outil de Google (PEPK). Ce choix se fait avant une publication en test ouvert ou en
production. La clé ne doit passer ni par ce dépôt, qui est public, ni par une conversation.

Si Google génère quand même une clé : ajouter son empreinte SHA-1 dans un deuxième client Android du projet Google
Cloud, désinstaller l'appli du téléphone, puis refaire les réglages. Les fichiers du SSD et de Drive ne bougent pas.

## Étapes, à faire par Julok

1. Créer le compte développeur sur play.google.com/console et faire vérifier son identité.
2. Créer l'appli, sans la publier. Nom de paquet : `fr.julok.esamsauvegarde`.
3. Régler la clé comme ci-dessus.
4. Ouvrir **Tests internes**, ajouter son adresse comme testeur, envoyer le fichier AAB.
5. Ouvrir le lien d'inscription sur le téléphone et installer.

Le fichier AAB se prépare comme l'APK signé, avec la commande `./gradlew :app:bundleRelease`.

## Pas vérifié

- Si Play demande de justifier la copie en arrière-plan (service « dataSync ») dès les tests internes. Hors tests
  internes, il faut une description et une courte vidéo montrant que Julok la lance lui-même.
- Android 18 annonce une limite plus stricte de ce même service. À étudier avant de viser cette version. L'envoi
  vers Drive n'est pas concerné : il utilise déjà le mécanisme conseillé par Google.

## Sources

- [Contrôle de l'identité des développeurs](https://support.google.com/android-developer-console/answer/16561738)
- [Calendrier du contrôle](https://developer.android.com/blog/posts/android-developer-verification-rolling-out-to-all-developers-on-play-console-and-android-developer-console)
- [Conditions des tests](https://support.google.com/googleplay/android-developer/answer/14151465)
- [Formulaire sur les données](https://support.google.com/googleplay/android-developer/answer/10787469)
- [Clé de signature](https://support.google.com/googleplay/android-developer/answer/9842756)
- [Services en arrière-plan](https://support.google.com/googleplay/android-developer/answer/13392821)
- [Android 18](https://developer.android.com/about/versions/18/features-and-changes)
