plugins {
    id("com.android.application")
    kotlin("android")
}

android {
    namespace = "app.householdhub"
    compileSdk = 36
    defaultConfig {
        applicationId = "app.householdhub"
        minSdk = 28
        targetSdk = 35
        versionCode = 26
        versionName = "0.26"
        // The folder that holds latest.json and the app files, ending in "/". Empty means updates are only sent from a paired browser.
        resValue("string", "update_source", providers.gradleProperty("updateSource").getOrElse(""))
    }
    // The app file does not name the commit it was built from.
    buildTypes { release { vcsInfo.include = false } }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    // The same web files the hub serves on a computer.
    sourceSets["main"].assets.srcDir(layout.buildDirectory.dir("web-assets"))
    packaging { resources.excludes += setOf("META-INF/INDEX.LIST", "META-INF/io.netty.*", "META-INF/{AL2.0,LGPL2.1}") }
}

kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

val copyWeb by tasks.registering(Sync::class) {
    from(rootProject.file("web"))
    into(layout.buildDirectory.dir("web-assets/web"))
}
tasks.named("preBuild") { dependsOn(copyWeb) }

repositories { google(); mavenCentral() }
dependencies {
    implementation(project(":hub"))
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.11.0")
    implementation("io.ktor:ktor-server-cio:3.6.3")
}
