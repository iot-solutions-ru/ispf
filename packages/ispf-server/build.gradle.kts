plugins {
    id("org.springframework.boot")
    id("io.spring.dependency-management")
}

// Override Spring Boot BOM pin (4.35.1) so runtime stays >= CEL 0.14 gencode and is current.
// Must match root force + CEL 0.16 gencode (runtime cannot be older than gencode).
extra["protobuf-java.version"] = "4.37.1"
// Pin (ADR-0059 registry). Align EmbeddedKafka with kafka_2.13 (Boot BOM otherwise forces older clients → CompressionType CNFE).
extra["kafka.version"] = "4.4.0"
// Pin (ADR-0059 registry): CVE-2026-118028 and earlier Tomcat CVEs. Keep in sync with root and AI agent; drop when the Boot BOM manages >= 11.0.30.
extra["tomcat.version"] = "11.0.30"
// Boot 4 splits Jackson: jackson-2-bom = com.fasterxml 2.x, jackson-bom = tools.jackson 3.x.
// Drop when Boot BOM >= these (nightly Trivy CRITICAL/HIGH).
extra["jackson-2-bom.version"] = "2.23.1"
extra["jackson-bom.version"] = "3.3.1"

configurations.all {
    exclude(group = "org.slf4j", module = "slf4j-reload4j")
    exclude(group = "ch.qos.reload4j", module = "reload4j")
}

// ispf-ai-agent depends on this project; include its outputs via soft classpath
// (not project()) to avoid a Gradle circular dependency.
val aiAgentProject = project(":packages:ispf-ai-agent")
val aiAgentMainOutput = aiAgentProject.layout.buildDirectory.dir("classes/java/main")
val aiAgentMainResources = aiAgentProject.layout.buildDirectory.dir("resources/main")
val aiAgentJar = aiAgentProject.tasks.named("jar")

dependencies {
    implementation("com.google.ortools:ortools-java:9.15.6755")
    implementation(project(":packages:ispf-core"))
    implementation(project(":packages:ispf-persistence"))
    implementation(project(":packages:ispf-server-spi"))
    implementation(project(":packages:ispf-server-config"))
    implementation(project(":packages:ispf-license"))
    implementation(project(":packages:ispf-concurrent"))
    implementation(project(":packages:ispf-server-driver"))
    implementation(project(":packages:ispf-server-workflow"))
    implementation(project(":packages:ispf-expression"))
    implementation(project(":packages:ispf-analytics-engine"))
    implementation(project(":packages:ispf-analytics-api"))
    implementation(project(":packages:ispf-analytics-core-ext"))
    implementation(project(":packages:ispf-driver-api"))
    implementation(project(":packages:ispf-plugin-blueprint"))
    implementation(project(":packages:ispf-plugin-workflow"))
    implementation(project(":packages:ispf-plugin-sim"))
    implementation(project(":packages:ispf-ai-api"))
    implementation(project(":packages:ispf-ai-openai-compatible"))
    implementation(project(":packages:ispf-ai-ollama"))

    implementation("io.nats:jnats:2.27.0")

    implementation("org.springframework.boot:spring-boot-starter-web")
    implementation("org.springframework.boot:spring-boot-starter-websocket")
    implementation("org.springframework.boot:spring-boot-starter-validation")
    implementation("org.springframework.boot:spring-boot-starter-actuator")
    implementation("org.springframework.boot:spring-boot-starter-data-jpa")
    implementation("org.springframework.boot:spring-boot-starter-data-redis")
    implementation("org.springframework.boot:spring-boot-starter-cache")
    implementation("org.springframework.boot:spring-boot-starter-security")
    implementation("org.springframework.boot:spring-boot-starter-security-oauth2-resource-server")

    runtimeOnly("org.postgresql:postgresql")
    runtimeOnly("com.h2database:h2")
    runtimeOnly("com.microsoft.sqlserver:mssql-jdbc")
    // ADR-0079: LGPL MariaDB Connector/J is the ISPF_DB client for MySQL 8.4 servers.
    // Never add GPL mysql-connector-j. A MariaDB *server* stays refused (client != server).
    runtimeOnly("org.mariadb.jdbc:mariadb-java-client")
    implementation("org.springframework.boot:spring-boot-starter-flyway")
    runtimeOnly("org.flywaydb:flyway-database-postgresql")
    runtimeOnly("org.flywaydb:flyway-sqlserver")
    runtimeOnly("org.flywaydb:flyway-mysql")
    // ADR-0080: Flyway's Oracle support (Apache-2.0). It brings no JDBC driver; see oracleLabJdbc.
    runtimeOnly("org.flywaydb:flyway-database-oracle")

    implementation("io.micrometer:micrometer-registry-prometheus")
    implementation("io.micrometer:micrometer-registry-otlp")
    implementation("io.micrometer:micrometer-tracing-bridge-otel")
    implementation("org.apache.cassandra:java-driver-core:4.19.4")

    implementation("org.apache.poi:poi-ooxml:6.0.1")
    implementation("org.apache.poi:poi:6.0.1")

    // Bundle manifest JSON Schema (ADR-0060). 3.x is Jackson 3 / JDK 17+ (same lane as ispf-server).
    implementation("com.networknt:json-schema-validator:3.0.9")

    // OpenAPI 3 specification generated from Spring MVC controllers (API-only; no Swagger UI webjar).
    implementation("org.springdoc:springdoc-openapi-starter-webmvc-api:3.3.0")

    // Parquet export (parquet-mr + Avro + hadoop-common, ~57 MB of the bootJar) is an optional
    // runtime module discovered via ServiceLoader (HistoryParquetExporter in ispf-core).
    // Build a slimmer server without it: ./gradlew bootJar -Pispf.exportParquet=false
    // -> GET .../history/export?format=parquet answers 501, cold archive reports "skipped".
    if (findProperty("ispf.exportParquet")?.toString() != "false") {
        runtimeOnly(project(":packages:ispf-export-parquet"))
    }

    testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
    testImplementation("org.springframework.boot:spring-boot-starter-security-test")
    testImplementation("org.springframework.boot:spring-boot-starter-data-jpa-test")
    testImplementation("org.mockito:mockito-core")
    testImplementation("org.awaitility:awaitility")
    // Application outbox Kafka transport + BL-142 KafkaDriverRuntimeIntegrationTest.
    // Keep in lockstep with extra["kafka.version"] and ispf-driver-kafka clients.
    implementation("org.apache.kafka:kafka-clients:4.4.0")
    testImplementation("io.github.embeddedkafka:embedded-kafka_2.13:4.4.0")
    testRuntimeOnly("org.scala-lang:scala-library:2.13.18")
    // Moquette + Paho for BL-142 MqttDriverRuntimeIntegrationTest (matches ispf-driver-mqtt).
    // Pin (ADR-0059 registry): Moquette declares Netty 4.1.x; lift to the patched 4.2 line.
    testImplementation(enforcedPlatform("io.netty:netty-bom:4.2.22.Final"))
    // 0.18.1+ via JitPack (Central still at 0.17 — Dependabot GHSA-5f42-97gr-vfhq / GHSA-9jjc-fw8x-fmwx).
    testImplementation("io.github.moquette-io.moquette:moquette-broker:0.18.1")
    testImplementation("org.eclipse.paho:org.eclipse.paho.client.mqttv3:1.2.5")
    testRuntimeOnly("com.h2database:h2")
    // ADR-0074: ClickHouse quality round-trip. The test stays off unless
    // ISPF_CLICKHOUSE_QUALITY_TCK=true, so default CI does not start a container.
    testImplementation("org.testcontainers:testcontainers-clickhouse:2.0.5")
    // ADR-0078: MSSQL Flyway baseline gate (skips when Docker unavailable).
    testImplementation("org.testcontainers:testcontainers-mssqlserver:2.0.5")
    // ADR-0079: MySQL 8.4 Flyway baseline gate (skips when Docker unavailable).
    testImplementation("org.testcontainers:testcontainers-mysql:2.0.5")
    // Application SQL logins: server-side identifier / literal quoting on a real PostgreSQL (skips without Docker).
    testImplementation("org.testcontainers:testcontainers-postgresql:2.0.5")
    // ADR-0080: Oracle Database Free gate (opt-in; needs oracleLabJdbc on the test classpath).
    testImplementation("org.testcontainers:testcontainers-oracle-free:2.0.5")
}

// ADR-0080: the Oracle JDBC thin driver (ojdbc, Oracle license terms) is a lab / customer classpath
// item. Never implementation or runtimeOnly: it must stay out of bootJar, the portable zip and the
// image. Only the opt-in Oracle gate (-Dispf.test.oracleDocker=true) and copyOracleLabJdbc use it.
val oracleLabJdbc: Configuration by configurations.creating {
    isCanBeConsumed = false
    isCanBeResolved = true
}

dependencies {
    oracleLabJdbc("com.oracle.database.jdbc:ojdbc17")
}

tasks.register<Copy>("copyOracleLabJdbc") {
    description = "Copies the lab Oracle JDBC driver to build/oracle-lab-jdbc (ADR-0080; not shipped)."
    from(oracleLabJdbc)
    into(layout.buildDirectory.dir("oracle-lab-jdbc"))
}

val webConsoleDistDir = rootProject.layout.projectDirectory.dir("apps/web-console/dist")

fun shouldEmbedWebConsole(): Boolean {
    // Opt-in only: auto-embedding a local apps/web-console/dist would pollute test
    // classpath and every bootJar. Release workflow passes -PembedWebConsole=true.
    if (findProperty("embedWebConsole")?.toString() != "true") {
        return false
    }
    val indexHtml = webConsoleDistDir.file("index.html").asFile
    if (!indexHtml.exists()) {
        throw GradleException(
            "embedWebConsole=true but apps/web-console/dist/index.html is missing. " +
                "Build the console first: (cd packages/ispf-sim-viz && npm ci) && cd apps/web-console && npm ci && npm run build"
        )
    }
    return true
}

tasks.named<org.springframework.boot.gradle.tasks.bundling.BootJar>("bootJar") {
    requiresUnpack("**/ortools-*.jar")
    archiveBaseName.set("ispf-server")
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
    dependsOn(aiAgentJar)
    classpath(aiAgentJar)
    from(rootProject.file("LICENSE")) { into("META-INF") }
    from(rootProject.file("NOTICE")) { into("META-INF") }
    doFirst {
        // Fail early on release builds that require an all-in-one JAR.
        shouldEmbedWebConsole()
    }
}

springBoot {
    buildInfo {
        excludes.set(setOf("time"))
    }
}

tasks.named<ProcessResources>("processResources") {
    // Builds the pack into build/generated. The classpath copy is applied by
    // ispf-ai-agent processResources; the committed JSON is not rewritten.
    dependsOn(rootProject.tasks.named("buildContextPack"))
    from(rootProject.file("gradle/driver-packs.json")) {
        into("driver-pack")
    }
    // In-console textbook: allowlisted Markdown also ships on the classpath for packaged installs.
    listOf("en", "ru").forEach { locale ->
        val docsLocale = rootProject.file("docs/$locale")
        if (docsLocale.isDirectory) {
            from(docsLocale) {
                include("*.md")
                into("platform-docs/$locale")
            }
        }
    }
    // All-in-one JAR: serve the built web console from classpath:/static when dist exists
    // (release workflow builds the console first; local bootJar skips when dist is absent).
    if (shouldEmbedWebConsole()) {
        from(webConsoleDistDir) {
            into("static")
        }
        logger.lifecycle("Embedding web-console from {}", webConsoleDistDir.asFile)
    }
}

val driverPacksDir = rootProject.layout.buildDirectory.dir("driver-packs")

fun driverPackEnsureTaskName(): String =
    if (System.getProperty("ispf.driver.packs") == "all") "ensureAllDriverPacks" else "ensureDevDriverPacks"

tasks.named<Test>("test") {
    dependsOn(tasks.named("bootBuildInfo"))
    dependsOn(rootProject.tasks.named(driverPackEnsureTaskName()))
    dependsOn(aiAgentProject.tasks.named("classes"))
    classpath += files(aiAgentMainOutput, aiAgentMainResources)
    val packsPath = driverPacksDir.get().asFile.absolutePath
    environment("ISPF_DRIVER_PACKS_DIR", packsPath)
    systemProperty("ISPF_DRIVER_PACKS_DIR", packsPath)
    systemProperty("junit.jupiter.execution.parallel.enabled", "false")
    if (System.getProperty("ispf.test.oracleDocker") == "true") {
        classpath += oracleLabJdbc
    }
    maxHeapSize = "10g"
    // Many @SpringBootTest classes in one JVM can pollute shared async shutdown (CI flakes).
    // forkEvery=1 is safest but ~1h wall on GHA; default 5 is a compromise (override via ISPF_TEST_FORK_EVERY).
    if (System.getenv("CI") != null) {
        val forkEveryProp = System.getenv("ISPF_TEST_FORK_EVERY") ?: "5"
        forkEvery = forkEveryProp.toLong().coerceAtLeast(1L)
        systemProperty("spring.test.context.cache.maxSize", "1")
    }
    useJUnitPlatform {
        if (System.getProperty("ispf.test.skipLoad") == "true") {
            excludeTags("load")
        }
        if (System.getProperty("ispf.test.skipFederation") == "true") {
            excludeTags("federation")
        }
        // ADR-0078 MSSQL Testcontainers (~1.5GB image) — opt-in: -Dispf.test.mssqlDocker=true
        if (System.getProperty("ispf.test.mssqlDocker") != "true") {
            excludeTags("mssql-docker")
        }
        // ADR-0079 MySQL 8.4 Testcontainers — opt-in: -Dispf.test.mysqlDocker=true
        if (System.getProperty("ispf.test.mysqlDocker") != "true") {
            excludeTags("mysql-docker")
        }
        // ADR-0080 Oracle Database Free Testcontainers — opt-in: -Dispf.test.oracleDocker=true
        if (System.getProperty("ispf.test.oracleDocker") != "true") {
            excludeTags("oracle-docker")
        }
    }
}

tasks.named<org.springframework.boot.gradle.tasks.run.BootRun>("bootRun") {
    dependsOn(rootProject.tasks.named(driverPackEnsureTaskName()))
    dependsOn(aiAgentProject.tasks.named("classes"))
    classpath += files(aiAgentMainOutput, aiAgentMainResources)
    environment("ISPF_DRIVER_PACKS_DIR", driverPacksDir.get().asFile.absolutePath)
}
