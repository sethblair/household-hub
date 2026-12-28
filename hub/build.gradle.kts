plugins {
    kotlin("jvm")
    kotlin("plugin.serialization")
    application
}

repositories { mavenCentral() }

dependencies {
    val ktor = "3.6.3"
    implementation("io.ktor:ktor-server-cio:$ktor")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.11.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.dmfs:lib-recur:0.17.1")
    implementation("io.nayuki:qrcodegen:1.8.0")
    runtimeOnly("org.slf4j:slf4j-nop:2.0.17")
    testImplementation(kotlin("test"))
    testImplementation("io.ktor:ktor-client-cio:$ktor")
}

kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }
java { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
application { mainClass.set("hub.MainKt") }
tasks.test { useJUnitPlatform() }

// A hub with stand-in lights, for trying the House screen: gradle :hub:fakeHome --args="[data folder] [web folder] [port]"
tasks.register<JavaExec>("fakeHome") {
    classpath = sourceSets["test"].runtimeClasspath
    mainClass.set("hub.FakeHomeKt")
    standardInput = System.`in`
}
