plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}

// Fournis par GitHub Actions lors d'une release ; absents en local.
val releaseVersion = providers.environmentVariable("ONDE_VERSION").orNull
val releaseKeystore = providers.environmentVariable("ONDE_KEYSTORE").orNull

android {
    namespace = "app.onde"
    compileSdk { version = release(37) { minorApiLevel = 2 } }
    defaultConfig {
        applicationId = "app.onde"
        minSdk = 26
        targetSdk = 36
        // 1.2.3 -> 10203 : doit augmenter à chaque version pour qu'Android accepte la mise à jour.
        versionCode = releaseVersion?.substringBefore('-')?.split('.')?.map(String::toInt)
            ?.let { (major, minor, patch) -> major * 10_000 + minor * 100 + patch } ?: 1
        versionName = releaseVersion ?: "1.0"
        // Dépôt dont les releases servent de mises à jour.
        buildConfigField("String", "REPOSITORY", "\"biliboobrian/Onde\"")
    }
    signingConfigs {
        if (releaseKeystore != null) create("release") {
            storeFile = file(releaseKeystore)
            storePassword = System.getenv("ONDE_KEYSTORE_PASSWORD")
            keyAlias = System.getenv("ONDE_KEY_ALIAS")
            keyPassword = System.getenv("ONDE_KEYSTORE_PASSWORD")
        }
    }
    buildTypes {
        debug { applicationIdSuffix = ".debug" }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // En local, on signe avec la clé de debug de la machine.
            signingConfig = signingConfigs.getByName(if (releaseKeystore != null) "release" else "debug")
        }
    }
    buildFeatures { compose = true; buildConfig = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        isCoreLibraryDesugaringEnabled = true
    }
    packaging { resources.excludes += "/META-INF/{AL2.0,LGPL2.1,DEPENDENCIES}" }
}

dependencies {
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs_nio:2.1.5")
    implementation("com.github.TeamNewPipe:NewPipeExtractor:v0.27.2")
    implementation("com.squareup.okhttp3:okhttp:5.5.1")

    implementation(platform("androidx.compose:compose-bom:2026.12.00"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended:1.7.8")
    implementation("androidx.activity:activity-compose:1.13.1")
    implementation("androidx.navigation:navigation-compose:2.10.2")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.11.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.1")
    implementation("androidx.core:core-ktx:1.20.0")
    implementation("androidx.palette:palette-ktx:1.1.0")
    implementation("com.materialkolor:material-kolor:5.0.1")
    implementation("sh.calvin.reorderable:reorderable:3.1.0")
    implementation("io.coil-kt.coil3:coil-compose:3.7.0")
    implementation("io.coil-kt.coil3:coil-network-okhttp:3.7.0")

    implementation("androidx.media3:media3-exoplayer:1.11.2")
    implementation("androidx.media3:media3-session:1.11.2")
    implementation("androidx.work:work-runtime-ktx:2.12.0")
    implementation("androidx.room:room-runtime:2.8.5")
    implementation("androidx.room:room-ktx:2.8.5")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20261213")
    ksp("androidx.room:room-compiler:2.8.5")
}
