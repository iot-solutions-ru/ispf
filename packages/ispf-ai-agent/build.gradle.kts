plugins {
    id("io.spring.dependency-management")
}

// Keep in sync with ispf-server / root protobuf force (CEL 0.16 gencode).
extra["protobuf-java.version"] = "4.37.1"
// Pin (ADR-0059 registry): CVE-2026-118028; keep in sync with ispf-server and root. Drop when the Boot BOM manages >= 11.0.30.
extra["tomcat.version"] = "11.0.30"
// Keep in sync with ispf-server (Boot 4 Jackson 2 + Jackson 3 BOM properties).
extra["jackson-2-bom.version"] = "2.23.1"
extra["jackson-bom.version"] = "3.3.1"

dependencyManagement {
    imports {
        mavenBom("org.springframework.boot:spring-boot-dependencies:4.2.1")
    }
}

dependencies {
    implementation(project(":packages:ispf-server"))
    implementation(project(":packages:ispf-persistence"))
    implementation(project(":packages:ispf-server-spi"))
    implementation(project(":packages:ispf-server-config"))
    implementation(project(":packages:ispf-license"))
    implementation(project(":packages:ispf-server-driver"))
    implementation(project(":packages:ispf-server-workflow"))
    implementation(project(":packages:ispf-core"))
    implementation(project(":packages:ispf-expression"))
    implementation(project(":packages:ispf-ai-api"))
    implementation(project(":packages:ispf-ai-openai-compatible"))
    implementation(project(":packages:ispf-ai-ollama"))
    implementation(project(":packages:ispf-driver-api"))
    implementation(project(":packages:ispf-plugin-blueprint"))
    implementation(project(":packages:ispf-plugin-workflow"))

    implementation("org.springframework.boot:spring-boot-starter-web")
    implementation("org.springframework.boot:spring-boot-starter-validation")
    implementation("org.springframework.boot:spring-boot-starter-jdbc")
    implementation("org.springframework.boot:spring-boot-starter-data-jpa")
    implementation("org.springframework.boot:spring-boot-starter-security")
    implementation("org.springframework.boot:spring-boot-starter-cache")
    implementation("org.springframework.boot:spring-boot-starter-actuator")
    implementation("io.micrometer:micrometer-core")

    testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
    testImplementation("org.springframework.boot:spring-boot-starter-security-test")
    testImplementation("org.mockito:mockito-core")
    testImplementation("org.assertj:assertj-core")
    testRuntimeOnly("com.h2database:h2")
}

val serverProject = project(":packages:ispf-server")

tasks.named<ProcessResources>("processResources") {
    dependsOn(rootProject.tasks.named("buildContextPack"))
    // Ship the pack just built from this checkout. The committed
    // src/main/resources copy stays untouched so a pull request does not have to
    // regenerate it; doLast replaces it on the classpath output only.
    val generatedPack = rootProject.layout.buildDirectory.file("generated/ai/context-pack.json")
    inputs.file(generatedPack).withPropertyName("generatedContextPack")
    val resourceRoot = destinationDirectory
    doLast {
        val generated = generatedPack.get().asFile
        if (!generated.isFile) {
            throw GradleException("Context pack was not generated: $generated")
        }
        val dest = resourceRoot.get().asFile.resolve("ai/context-pack.json")
        dest.parentFile.mkdirs()
        generated.copyTo(dest, overwrite = true)
    }
}

tasks.named<Test>("test") {
    dependsOn(rootProject.tasks.named("ensureDevDriverPacks"))
    dependsOn(serverProject.tasks.named("processTestResources"))
    // SpringBootTests share server test application-*.yml and fixture bundles.
    classpath += files(serverProject.layout.buildDirectory.dir("resources/test"))
    val packsPath = rootProject.layout.buildDirectory.dir("driver-packs").get().asFile.absolutePath
    environment("ISPF_DRIVER_PACKS_DIR", packsPath)
    systemProperty("ISPF_DRIVER_PACKS_DIR", packsPath)
    systemProperty("junit.jupiter.execution.parallel.enabled", "false")
    maxHeapSize = "4g"
    useJUnitPlatform()
}
