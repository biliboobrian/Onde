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

## Publier une version

    git tag v1.2.3
    git push origin v1.2.3

GitHub Actions compile l'APK signé et crée la release. Un suffixe (`v1.2.3-beta1`) donne une préversion. La clé de signature est dans les secrets `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD` et `KEY_ALIAS` du dépôt.
