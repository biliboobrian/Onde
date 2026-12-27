pluginManagement { repositories { google(); mavenCentral(); gradlePluginPortal() } }
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        maven("https://jitpack.io") { content { includeGroupByRegex("com\\.github\\..*") } }
    }
}
rootProject.name = "Onde"
include(":core", ":server")
// L'image Docker du serveur se construit sans le SDK Android.
if (System.getenv("ONDE_SERVER_ONLY") == null) include(":app")
