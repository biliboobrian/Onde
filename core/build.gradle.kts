plugins { kotlin("jvm") }

// Code commun à l'app Android et au serveur web : fournisseurs, correspondances, radios, imports.
java { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

dependencies {
    api("com.github.TeamNewPipe:NewPipeExtractor:v0.27.2")
    api("com.squareup.okhttp3:okhttp:5.5.1")
    api("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.2")
    // Annotations seules : Track est aussi une table de la base Room de l'app.
    api("androidx.room:room-common:2.8.5")
    // Fourni par Android ; le serveur l'ajoute lui-même.
    compileOnly("org.json:json:20261213")
}
