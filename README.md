# Onde

Lecteur de musique Android (Kotlin, Jetpack Compose, Media3), à l'interface inspirée d'[Echo](https://github.com/brahmkshatriya/echo). La recherche et les flux audio viennent de YouTube et de SoundCloud, par [NewPipeExtractor](https://github.com/TeamNewPipe/NewPipeExtractor).

- Recherche de titres, vidéos, albums et playlists
- YouTube et SoundCloud réunis : recherche, radios, playlists, cache et hors-ligne (hors titres SoundCloud réservés aux abonnés), chaque fournisseur pouvant être désactivé
- Audiomack et Bandcamp en option (Réglages › Fournisseurs) : recherche, albums, cache et hors-ligne ; Audiomack par l'API de son site web, Bandcamp par NewPipeExtractor
- Radios de titres similaires, à partir d'un titre ou d'une recherche, où les clips laissent place à leur version audio officielle
- Playlists : création, réorganisation, import d'albums, mode hors-ligne
- Import de playlists Deezer, Spotify et YouTube par leur lien, ou d'un fichier CSV
- Cache pour les coupures réseau : préchargement des prochains titres et bascule sur les titres en cache
- « Préparer un trajet » : plusieurs heures de musique téléchargées d'un coup
- Pages artiste, volume homogène entre les titres, titres et artistes à ne plus proposer
- Mix du jour téléchargé la nuit, en Wi-Fi et en charge
- Minuteur de sommeil et égaliseur à cinq bandes
- Recherche et tri dans la bibliothèque
- En voiture : bibliothèque et recherche sur l'écran de l'autoradio (Android Auto, ou Bluetooth si le téléphone le permet)
- Export et import de la bibliothèque, avec une sauvegarde automatique hebdomadaire

## Compiler

Il faut un JDK 21 et le SDK Android 37.2, dont le chemin est indiqué dans `local.properties` (`sdk.dir=...`).

    ./gradlew assembleDebug

L'APK est créé dans `app/build/outputs/apk/debug/`.

## En cas de panne de lecture

YouTube change régulièrement. Mettre à jour la version de NewPipeExtractor dans `app/build.gradle.kts` suffit en général. Le workflow « Surveillance YouTube » teste la lecture chaque jour, ouvre un ticket en cas de panne et prépare une branche quand une nouvelle version sort.

## Publier une version

Décrire les nouveautés dans `CHANGELOG.md`, sous un titre `## 1.2.3` : l'app affiche ce texte quand elle propose la mise à jour. Puis :

    git tag v1.2.3
    git push origin v1.2.3

GitHub Actions compile l'APK signé et crée la release. Un suffixe (`v1.2.3-beta1`) donne une préversion. La clé de signature est dans les secrets `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD` et `KEY_ALIAS` du dépôt.

## Licence

[GPL-3.0](LICENSE), comme NewPipeExtractor dont l'app dépend. Projet indépendant, sans lien avec YouTube ni Echo.
