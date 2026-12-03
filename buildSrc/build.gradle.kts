plugins {
    `kotlin-dsl`
}

repositories {
    // kotlin-stdlib for kotlin-dsl is on Maven Central. The plugin marker is portal-only.
    mavenCentral()
    gradlePluginPortal()
}
