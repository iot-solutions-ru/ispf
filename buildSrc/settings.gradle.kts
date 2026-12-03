pluginManagement {
    repositories {
        // kotlin-stdlib for kotlin-dsl is on Maven Central. The plugin marker
        // itself is only on the Plugin Portal; a portal blip is reported as
        // "was not found". tools/ci/gradlew-retry.sh retries that lookup in CI.
        mavenCentral()
        gradlePluginPortal()
    }
}

rootProject.name = "buildSrc"
