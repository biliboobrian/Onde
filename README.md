# Onde

Lecteur de musique Android (Kotlin, Jetpack Compose, Media3), à l'interface inspirée d'[Echo](https://github.com/brahmkshatriya/echo). La recherche et les flux audio passent par [NewPipeExtractor](https://github.com/TeamNewPipe/NewPipeExtractor).

- Recherche de titres, vidéos, albums et playlists
- Radios de titres similaires, à partir d'un titre ou d'une recherche
- Playlists : création, réorganisation, import d'albums, mode hors-ligne
- Cache pour les coupures réseau : préchargement des prochains titres et bascule sur les titres en cache

## Compiler

Il faut un JDK 21 et le SDK Android 37.2, dont le chemin est indiqué dans `local.properties` (`sdk.dir=...`).

    ./gradlew assembleDebug

L'APK est créé dans `app/build/outputs/apk/debug/`.

## En cas de panne de lecture

YouTube change régulièrement. Mettre à jour la version de NewPipeExtractor dans `app/build.gradle.kts` suffit en général.
