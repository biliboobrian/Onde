# Onde, copie avec widget

Copie de [biliboobrian/Onde](https://github.com/biliboobrian/Onde) (GPL-3.0). `main` suit l'original. Le travail se fait sur la branche `widget`. Répondre en français, code commenté en français comme l'existant.

## Objectif

Utiliser Onde à la place de Spotify : un widget d'accueil Android pour écouter et parcourir la bibliothèque sans ouvrir l'app, et un bon fonctionnement avec Android Auto. Appareil visé : Pixel 8. À terme, proposer le widget à l'auteur d'Onde.

## État au 31/12/2026

- Widget écrit, compilé avec succès par GitHub Actions. **Jamais essayé sur un téléphone.**
- Android Auto (favoris, playlists, recherche, voix) existait déjà dans l'original, via `CarLibrary` et `PlaybackService`. Hors Play Store, il faut « Sources inconnues » dans les paramètres développeur d'Android Auto.
- L'import Spotify (lien ou CSV) existait déjà : voir `core/.../data/Imports.kt`. Une colonne « Playlist name » crée plusieurs playlists. Les titres likés arrivent dans une playlist, pas dans les Favoris.

## Comment marche le widget

- `app/.../widget/OndeWidget.kt` : affichage et actions. Chaque action ouvre un `MediaController` temporaire vers `PlaybackService`, puis le relâche une fois le service au premier plan.
- `app/.../widget/WidgetListService.kt` : lignes de la liste, fournies par `CarLibrary`. Un titre a l'identifiant `dossier|id`. `dossier|` sans titre lit depuis le début.
- `Settings.widgetFolder` : dossier ouvert. `PlaybackService.updateWidget()` : titre et état. `OndeApp` : relecture de la liste quand la bibliothèque change. `MainActivity.SEARCH` : loupe.
- Ressources : `layout/widget.xml`, `layout/widget_row.xml`, `drawable/ic_widget_*.xml`, `xml/widget_info.xml`.

## À vérifier sur le téléphone

1. Lecture, pause, suivant et précédent, app ouverte puis fermée.
2. Ouvrir une playlist, lancer un titre, revenir en arrière, bouton lecture d'un dossier.
3. Loupe : ouvre la recherche.
4. Pochette et titre à jour après un changement, et après l'arrêt du service.
5. Lisibilité à la taille par défaut (4 x 3) et redimensionné.

## Idées pour la suite

- Clé de signature stable pour les versions d'essai : la clé de debug change sans doute à chaque compilation, ce qui oblige à désinstaller et efface la bibliothèque.
- Import des titres likés directement dans les Favoris.
- Widgets d'Android Auto : encore en bêta en décembre 2026, compatibilité non garantie.

## Compiler

JDK 21 et SDK Android 37.2 : `./gradlew :app:assembleDebug`. Sinon, pousser sur `widget` lance `.github/workflows/essai.yml` (artifact `onde-essai`). La version d'essai (`app.onde.debug`) s'installe à côté de l'officielle et ne se met pas à jour seule.

Ne jamais ajouter au dépôt, qui est public, de clé, de secret, ni d'export Spotify. Retirer ce fichier et `essai.yml` d'une éventuelle proposition à l'auteur.
