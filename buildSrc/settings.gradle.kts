pluginManagement {
    repositories {
        // kotlin-stdlib for kotlin-dsl is on Maven Central. The plugin marker
        // itself is only on the Plugin Portal. tools/ci/gradlew-retry.sh retries
        // a lookup only when that failure block also contains an HTTP error.
        mavenCentral()
        gradlePluginPortal()
    }
}

rootProject.name = "buildSrc"
