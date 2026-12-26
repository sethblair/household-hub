pluginManagement { repositories { google(); mavenCentral(); gradlePluginPortal() } }
rootProject.name = "household-hub"
include(":hub")
// The tablet app needs the Android SDK. The hub alone builds without it.
if (System.getenv("ANDROID_HOME") != null || file("local.properties").exists()) include(":android")
