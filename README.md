# Onde

Lecteur de musique Android (Kotlin, Jetpack Compose, Media3), à l'interface inspirée d'[Echo](https://github.com/brahmkshatriya/echo). La recherche et les flux audio viennent de YouTube et de SoundCloud, par [NewPipeExtractor](https://github.com/TeamNewPipe/NewPipeExtractor).

- Recherche de titres, vidéos, albums et playlists
- YouTube et SoundCloud réunis : recherche, radios, playlists, cache et hors-ligne (hors titres SoundCloud réservés aux abonnés), chaque fournisseur pouvant être désactivé
- Audiomack, Bandcamp et hearthis.at aussi, chacun pouvant être désactivé (Réglages › Fournisseurs) : recherche, albums ou playlists, cache et hors-ligne ; Audiomack par l'API de son site web, Bandcamp par NewPipeExtractor, hearthis.at par son API publique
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

## Onde web

Onde existe aussi pour le navigateur : un serveur à héberger chez soi, qui va chercher les titres, les garde dans un
cache commun, et sert un site installable (PWA) avec les mêmes fonctions que l'app — recherche chez les quatre
fournisseurs, radios, playlists, imports, trajets, mix du jour, hors-ligne, mode voiture. Chaque compte a sa
bibliothèque ; l'inscription se fait sur invitation.

    docker compose up -d --build

Le site écoute sur le port 8080 (`PORT`). Au premier démarrage, le serveur écrit dans ses journaux
(`docker compose logs onde`) le lien qui crée le compte administrateur : `http://serveur:8080/#/inscription/<jeton>`.
Pour choisir ce jeton, renseigner `ADMIN_SETUP_TOKEN`. Les comptes suivants s'invitent depuis Réglages → Inviter
quelqu'un (lien à usage unique, valable 30 jours).

| Variable | Rôle | Par défaut |
| --- | --- | --- |
| `PORT` | Port publié sur la machine | `8080` |
| `ADMIN_SETUP_TOKEN` | Jeton du lien qui crée le premier compte | tiré au hasard, écrit dans les journaux |
| `CACHE_LIMIT_MB` | Taille du cache audio commun ; plein, les titres écoutés il y a le plus longtemps partent. Valeur de départ : une fois réglée dans Réglages → Disque, c'est ce réglage qui compte | `20000` |
| `MUSIC_DIR` | Dossier de la machine où ranger les fichiers audio (un autre disque, par exemple) | vide : dans le volume `onde-data` |
| `TZ` | Fuseau horaire (le mix du jour se prépare la nuit) | `Europe/Paris` |

Tout l'état (comptes, bibliothèques, cache audio, pochettes) est dans le volume `onde-data`. Avec `MUSIC_DIR`, les
fichiers audio vont dans ce dossier de la machine, monté sur `/music` : il doit appartenir à l'utilisateur 1000
(`chown 1000 /mnt/disque/musique`). Les titres déjà en cache ne sont pas déplacés : ils se retéléchargent à la
demande, ou se copient à la main depuis `audio/` dans le volume. Hors Compose, la variable du serveur est `AUDIO_DIR`.

Le hors-ligne et
l'installation du site demandent HTTPS : placer le serveur derrière un proxy qui s'en charge (Caddy, Traefik, nginx)
et lui faire transmettre `X-Forwarded-Proto` et `X-Forwarded-For`.

Le code est réparti en modules : `core` (catalogue et fournisseurs, partagé avec l'app), `app` (Android),
`server` (API Ktor, SQLite, cache audio) et `web` (site Svelte). Pour développer : `./gradlew :server:run` avec
`PORT=8123`, puis `npm run dev` dans `web/`. Une étiquette `web-v1.2.3` publie l'image sur ghcr.io.

## Licence

[GPL-3.0](LICENSE), comme NewPipeExtractor dont l'app dépend. Projet indépendant, sans lien avec YouTube ni Echo.
