plugins {
    kotlin("jvm")
    application
}

// Onde pour le navigateur : API, comptes, cache audio, et le site compilé servi au même endroit.
java { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

application { mainClass.set("app.onde.server.MainKt") }

dependencies {
    implementation(project(":core"))
    implementation("io.ktor:ktor-server-netty:3.6.3")
    implementation("io.ktor:ktor-server-compression:3.6.3")
    implementation("org.xerial:sqlite-jdbc:3.55.0.0")
    implementation("org.json:json:20261213")
    implementation("ch.qos.logback:logback-classic:1.6.10")
    testImplementation("junit:junit:4.13.2")
}
