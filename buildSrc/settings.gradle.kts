pluginManagement {
    repositories {
        // kotlin-stdlib for kotlin-dsl is on Maven Central. The plugin marker
        // itself is only on the Plugin Portal. A portal blip is reported as
        // "Plugin [id: ...] was not found" with no HTTP cause unless --info
        // is on. tools/ci/gradlew-retry.sh retries that message once, with --info.
        mavenCentral()
        gradlePluginPortal()
    }
}

rootProject.name = "buildSrc"
