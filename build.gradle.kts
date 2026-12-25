import net.ltgt.gradle.errorprone.errorprone

plugins {
    java
    id("org.springframework.boot") version "4.2.1" apply false
    id("io.spring.dependency-management") version "1.1.7" apply false
    id("net.ltgt.errorprone") version "5.2.0" apply false
    // SBOM for the nightly dependency vulnerability scan (Trivy): ./gradlew cyclonedxBom
    id("org.cyclonedx.bom") version "3.6.1"
}

// Aggregate CycloneDX SBOM over every module's runtimeClasspath (server + all driver packs + AI
// providers): build/reports/cyclonedx/bom.json. Nightly CI scans it with Trivy (see nightly.yml).
// Only shipped classpaths: test-only libraries (embedded brokers, fixtures) are not attack surface.
tasks.cyclonedxBom {
    componentName.set("ispf-platform")
}
allprojects {
    tasks.withType<org.cyclonedx.gradle.CyclonedxDirectTask>().configureEach {
        includeConfigs.set(listOf("runtimeClasspath"))
    }
}

allprojects {
    group = "com.ispf"
    version = findProperty("version")?.toString() ?: "0.1.0-SNAPSHOT"

    repositories {
        mavenCentral()
        // Moquette 0.18.x (GHSA-5f42-97gr-vfhq / GHSA-9jjc-fw8x-fmwx) is not on Maven Central yet
        // (Central still tops out at 0.17). JitPack builds the GitHub tag for test-only brokers.
        maven("https://jitpack.io") {
            content {
                includeGroupByRegex("io\\.github\\.moquette-io(\\..+)?")
            }
        }
    }
}

/**
 * JaCoCo coverage floors per module (code-analysis F-02): LINE and BRANCH covered ratio.
 *
 * Ratchet policy: the floors sit ~3 pp (line) / ~4 pp (branch) under the measured CI baseline of
 * 2026-09-20 (pr-fast slice: `-Dispf.test.skipLoad=true -Dispf.test.skipFederation=true`).
 * Raise a floor when a module's coverage grows; never lower one silently вЂ” a drop means tests
 * were deleted or untested code landed, and that is exactly what the gate is for.
 * Modules absent from this map only get a report (`coverageReport`), no verification.
 */
val coverageFloors: Map<String, Pair<Double, Double>> = mapOf(
    //  module                    line  branch   (baseline: line / branch)
    "ispf-core" to (0.31 to 0.13),             // 34.5 / 17.3
    "ispf-expression" to (0.61 to 0.46),       // 64.7 / 50.5
    "ispf-plugin-blueprint" to (0.45 to 0.28), // 48.0 / 32.4
    "ispf-plugin-workflow" to (0.72 to 0.52),  // 75.6 / 56.3
    "ispf-server" to (0.61 to 0.43),           // 64.7 / 47.3
    "ispf-ai-agent" to (0.56 to 0.35),         // 59.3 / 39.8
)

subprojects {
    apply(plugin = "java")
    apply(plugin = "jacoco")

    if (name.startsWith("ispf-driver-")
        && name != "ispf-driver-api"
        && name != "ispf-driver-ddk"
        && name != "ispf-driver-stub-kit"
    ) {
        apply(plugin = "ispf-driver-pack")
    }

    // Spring Boot BOM manages commons-lang3 at 3.20.0; override for Dependabot GHSA-j288-q9x7-2f5v
    // (CVE-2025-48924, patched ≥ 3.18.0) and keep the pin explicit past the BOM.
    pluginManager.withPlugin("io.spring.dependency-management") {
        extra["commons-lang3.version"] = "3.21.0"
        // Boot 4.1.2 BOM manages MariaDB Connector/J 3.5.10 (Dependabot #148–#151).
        extra["mariadb.version"] = "3.5.11"
        // Boot 4.2.1 BOM manages OpenTelemetry 1.68.0 (GHSA-ccrj-gw8r-854m, API ≤ 1.66.0).
        extra["opentelemetry.version"] = "1.69.1"
    }

    java {
        toolchain {
            languageVersion.set(JavaLanguageVersion.of(25))
        }
    }

    tasks.withType<JavaCompile> {
        options.encoding = "UTF-8"
        options.compilerArgs.add("-parameters")
    }

    // Static analysis (code-analysis F-02): Error Prone runs inside javac on every compile.
    // ERROR-severity bug patterns fail the build; WARNING patterns are reported. Local opt-out
    // for a quick iteration: -Pispf.errorprone=false (CI always compiles with it on).
    // Skip under CodeQL autobuild: the extractor tracer + Error Prone OOMs the default runner
    // heap on a full-tree testClasses compile (seen with Error Prone 2.51 / Gradle 9.8.2).
    val codeQlBuild = !System.getenv("CODEQL_DIST").isNullOrBlank()
    if (!codeQlBuild && findProperty("ispf.errorprone")?.toString() != "false") {
        apply(plugin = "net.ltgt.errorprone")
        dependencies {
            "errorprone"("com.google.errorprone:error_prone_core:2.54.0")
        }
        tasks.withType<JavaCompile> {
            options.errorprone {
                disableWarningsInGeneratedCode.set(true)
                // Promoted from WARNING: each of these is a real defect class that was found and fixed in the
                // 2026-09 sweep (wire bytes depending on the JVM default charset, unclosed directory streams,
                // racy counters, literal "%s" in exception messages, swapped arguments, dead conditions).
                error(
                    "DefaultCharset",
                    "StreamResourceLeak",
                    "NonAtomicVolatileUpdate",
                    "OrphanedFormatString",
                    "ArgumentSelectionDefectChecker",
                    "AlreadyChecked",
                    "DuplicateBranches",
                    "MissingOverride",
                )
                // Repo-wide opt-outs — style checks that are not bug patterns; keep each with a reason.
                disable(
                    "MissingSummary",    // Javadoc summary-fragment style (Google style guide), not a defect
                    "InvalidInlineTag",  // Javadoc `{@code}` vs backticks — docs hygiene, not a defect
                    "EscapedEntity",     // Javadoc HTML entities — same
                    "AddressSelection",  // InetAddress.getByName(host) is the intended API for driver hosts;
                                         // multi-homed selection is the operator's DNS concern
                    "StringSplitter",    // literal delimiter splits (",", ":", "\\.") are intentional;
                                         // Guava Splitter is not on the driver classpath
                    "ArrayRecordComponent", // protocol frames legitimately carry byte[] payloads
                    "NotJavadoc",        // record-component // comments are intentional; @param noise
                    "UnusedVariable",    // many constructor-injected / SPI fields are reserved for
                                         // neighboring modules; tracked separately from bug patterns
                    "UnusedMethod",      // private helpers in bootstrap/fixture builders stay for clarity
                    "JavaDurationGetSecondsToToSeconds", // getSeconds() is intentional for coarse budgets
                    "MutablePublicArray", // role-constant arrays are documented platform API
                    "OperatorPrecedence", // existing boolean expressions are reviewed; parens noise
                    "CanonicalDuration", // Duration.ofMinutes/ofHours used for readability
                    "NonApiType",        // Spring/internal types used at module boundaries by design
                    "InlineMeSuggester", // CEL / third-party migration hints are not defects
                    "EmptyCatch",        // best-effort teardown in drivers/tests; comment noise elsewhere
                    "EnumOrdinal",       // plan/severity ordinal ranks are intentional wire formats
                    "BooleanLiteral",    // Boolean.TRUE.equals / parseLiteral idioms are clearer null-safe
                    "StringCaseLocaleUsage", // ASCII tags/ids; Locale.ROOT already applied in hot paths
                    "LongDoubleConversion", // Redis score casting is intentional for sorted sets
                    "InvalidLink",       // Javadoc link resolution against JDK methods — docs hygiene
                    "ClosingStandardOutputStreams", // MCP stdio owns System.out for the session
                    "AvoidCommonTypeNames", // protocol nested Record types are domain-local
                    "RefactorSwitch",    // existing switches reviewed; mechanical rewrite risk
                    "JavaUtilDate",      // legacy mail/date APIs in drivers pending Instant migration
                )
            }
        }
    }

    tasks.withType<Test> {
        useJUnitPlatform()
        maxParallelForks = 1
        systemProperty("junit.jupiter.execution.parallel.enabled", "false")
        // JDK 25 logs these from every forked test JVM, and CI forkEvery=5 fills the pr-fast
        // log with them. Netty and z3-turnkey call System.load from the unnamed classpath.
        // JaCoCo and Mockito append the boot classpath, which already turns CDS off;
        // -Xshare:off only skips that message.
        jvmArgs(
            "--enable-native-access=ALL-UNNAMED",
            "-Xshare:off",
        )
    }

    // Coverage: `./gradlew coverageReport` after tests writes
    // <module>/build/reports/jacoco/test/jacocoTestReport.xml (Codecov/Sonar-style tooling);
    // `./gradlew coverageVerify` fails the build when a module in coverageFloors drops below its floor.
    extensions.configure<JacocoPluginExtension> {
        toolVersion = "0.8.14"
    }
    tasks.withType<JacocoReport> {
        reports {
            xml.required.set(true)
            html.required.set(true)
            csv.required.set(false)
        }
    }
    coverageFloors[name]?.let { (lineFloor, branchFloor) ->
        tasks.withType<JacocoCoverageVerification> {
            violationRules {
                rule {
                    limit {
                        counter = "LINE"
                        value = "COVEREDRATIO"
                        minimum = lineFloor.toBigDecimal()
                    }
                }
                rule {
                    limit {
                        counter = "BRANCH"
                        value = "COVEREDRATIO"
                        minimum = branchFloor.toBigDecimal()
                    }
                }
            }
        }
    }

    dependencies {
        constraints {
            implementation("org.apache.commons:commons-lang3:3.22.0")
            implementation("org.xerial.snappy:snappy-java:1.1.10.12")
            implementation("com.google.guava:guava:33.8.0-jre")
            implementation("org.mariadb.jdbc:mariadb-java-client:4.0.0")
            implementation("org.apache.kerby:kerby-asn1:2.1.2")
            implementation("org.apache.kerby:kerb-core:2.1.2")
            implementation("org.apache.kerby:kerb-util:2.1.2")
            implementation("org.apache.kerby:kerby-config:2.1.2")
            implementation("org.apache.kerby:kerb-simplekdc:2.1.2")
            implementation("io.opentelemetry:opentelemetry-api:1.69.1")
        }
        testRuntimeOnly("org.junit.platform:junit-platform-launcher")
    }

    // Pin (ADR-0059 registry). Keep protobuf runtime ahead of CEL / OTel gencode (runtime must be >= gencode).
    // Without this, CEL 0.14+ can fail with ProtobufRuntimeVersionException when an older
    // transitive protobuf-java (e.g. 4.34.x from Micrometer/OTel) wins resolution.
    // Bouncy Castle is pulled transitively at 1.78.1 (Eclipse Milo) and 1.82 (hadoop-common); both carry
    // CRITICAL CVEs (CVE-2025-14813, CVE-2026-8763, CVE-2026-13506). Crypto must resolve to one patched line.
    // Pin (ADR-0059 registry): drop when Milo/Hadoop declare >= 1.85.
    configurations.configureEach {
        resolutionStrategy {
            force(
                "com.google.protobuf:protobuf-java:4.37.1",
                "com.google.protobuf:protobuf-java-util:4.37.1",
                "com.google.protobuf:protobuf-javalite:4.37.1",
                "org.bouncycastle:bcprov-jdk18on:1.87",
                "org.bouncycastle:bcpkix-jdk18on:1.87",
                "org.bouncycastle:bcutil-jdk18on:1.87",
                // kafka-clients 4.3.1 -> lz4-java 1.10.2 (CVE-2026-59949); hadoop-common 3.5.0 ->
                // commons-configuration2 2.10.1 (CVE-2026-45205). Drop when the parents move.
                "at.yawk.lz4:lz4-java:1.16.0",
                "org.apache.commons:commons-configuration2:2.15.1",
                // Dependabot GHSA-j288-q9x7-2f5v (CVE-2025-48924): lang3 < 3.18.0.
                // Boot 4.1.1 manages 3.20.0; force+eachDependency pin 3.21.0 so the graph
                // and Dependabot alert #112 stay on a patched line past the BOM.
                "org.apache.commons:commons-lang3:3.22.0",
                // Graph still resolved these below the patched line: snappy 1.1.10.7
                // (GHSA-q233-g92q-qxp6 / GHSA-xqrx-qh46-34m7 / GHSA-gwq9-9ffj-mvrv, fixed in
                // 1.1.10.9), Guava 33.4.8-jre (GHSA-xxph-c9ww-hj94), Kerby 2.0.3
                // (GHSA-x6vc-x4v4-hjhr). Drop when Hadoop / Parquet / Kafka declare them.
                "org.xerial.snappy:snappy-java:1.1.10.12",
                "com.google.guava:guava:33.8.0-jre",
                // Dependabot #148–#151 (CVE-2026-119210 / 119276 / 119280 / 119281): Connector/J
                // < 3.5.11. Drop when Boot's mariadb.version is ≥ 3.5.11.
                "org.mariadb.jdbc:mariadb-java-client:4.0.0",
                "org.apache.kerby:kerby-asn1:2.1.2",
                "org.apache.kerby:kerb-core:2.1.2",
                "org.apache.kerby:kerb-util:2.1.2",
                "org.apache.kerby:kerby-config:2.1.2",
                "org.apache.kerby:kerb-simplekdc:2.1.2",
                "io.opentelemetry:opentelemetry-api:1.69.1",
                // Dependabot / Trivy GHSA stream: Jackson / Log4j / Tomcat. Boot 4.2.1 still
                // manages jackson-2-bom 2.21.9 / jackson-bom (tools.jackson) 3.1.9; Boot modules
                // override those extras, and force+rules here keep non-Boot classpaths aligned.
                // Drop pins when Boot catches up.
                "com.fasterxml.jackson:jackson-bom:2.23.1",
                "com.fasterxml.jackson.core:jackson-core:2.23.1",
                "com.fasterxml.jackson.core:jackson-databind:2.23.1",
                // annotations tracks major.minor only (no 2.23.1 artifact on Central).
                "com.fasterxml.jackson.core:jackson-annotations:2.23",
                "tools.jackson:jackson-bom:3.3.1",
                "tools.jackson.core:jackson-core:3.3.1",
                "tools.jackson.core:jackson-databind:3.3.1",
                "org.apache.tomcat.embed:tomcat-embed-core:11.0.30",
                "org.apache.tomcat.embed:tomcat-embed-el:11.0.30",
                "org.apache.tomcat.embed:tomcat-embed-websocket:11.0.30",
                "org.apache.logging.log4j:log4j-api:2.26.1",
            )
            eachDependency {
                when (requested.group) {
                    "org.apache.commons" -> {
                        if (requested.name == "commons-lang3") {
                            useVersion("3.21.0")
                        }
                    }
                    "org.xerial.snappy" -> {
                        if (requested.name == "snappy-java") {
                            useVersion("1.1.10.12")
                        }
                    }
                    "com.google.guava" -> {
                        if (requested.name == "guava") {
                            useVersion("33.8.0-jre")
                        }
                    }
                    "org.mariadb.jdbc" -> {
                        if (requested.name == "mariadb-java-client") {
                            useVersion("3.5.11")
                        }
                    }
                    "org.apache.kerby" -> useVersion("2.1.2")
                    "io.opentelemetry" -> {
                        val current = requested.version ?: return@eachDependency
                        if (current.startsWith("1.") && !current.contains("-")) {
                            useVersion("1.69.1")
                        }
                    }
                    "com.fasterxml.jackson", "com.fasterxml.jackson.core",
                    "com.fasterxml.jackson.datatype", "com.fasterxml.jackson.module",
                    "com.fasterxml.jackson.dataformat" -> {
                        // Keep Jackson 2 on the patched 2.23.x line (nightly Trivy CRITICAL/HIGH).
                        // jackson-annotations releases as 2.23 (no patch builds on Central).
                        when {
                            requested.name == "jackson-annotations" -> useVersion("2.23")
                            requested.name == "jackson-bom" ||
                                requested.name.startsWith("jackson-") -> useVersion("2.23.1")
                        }
                    }
                    "tools.jackson", "tools.jackson.core",
                    "tools.jackson.datatype", "tools.jackson.module",
                    "tools.jackson.dataformat" -> {
                        if (requested.name == "jackson-bom" ||
                            requested.name.startsWith("jackson-")
                        ) {
                            useVersion("3.3.1")
                        }
                    }
                    // ADR-0059: align with the force entries and Boot extras (CVE-2026-118028).
                    // Drop when the Spring Boot BOM and transitive dependencies use >= 11.0.30.
                    "org.apache.tomcat.embed" -> useVersion("11.0.30")
                    "org.eclipse.jetty" -> {
                        val current = requested.version ?: return@eachDependency
                        when {
                            // 9.4.x has no patched Central release past 9.4.58.v20250814; parquet
                            // excludes Jetty from hadoop-common instead (see ispf-export-parquet).
                            current.startsWith("9.4") -> useVersion("9.4.58.v20250814")
                            current.startsWith("12.0") -> useVersion("12.0.40")
                            current.startsWith("12.1") -> useVersion("12.1.14")
                        }
                    }
                    "io.netty" -> {
                        if (!requested.name.startsWith("netty-")) {
                            return@eachDependency
                        }
                        val current = requested.version ?: return@eachDependency
                        when {
                            current.startsWith("4.1") -> useVersion("4.1.137.Final")
                            current.startsWith("4.2") -> useVersion("4.2.18.Final")
                        }
                    }
                }
            }
        }
    }
}

// Cross-subproject test serialization removed (issue #65 long-term). Server tests use forkEvery=1
// in CI; @Isolated / @Tag("federation") gate slow suites. Opt-in for local flake hunts:
// -Dispf.test.serializeSubprojects=true
gradle.projectsEvaluated {
    if (System.getProperty("ispf.test.serializeSubprojects") != "true") return@projectsEvaluated
    val testTasks = subprojects
        .flatMap { project -> project.tasks.withType<Test>().toList() }
        .sortedBy { it.path }
    for (index in 1 until testTasks.size) {
        testTasks[index].mustRunAfter(testTasks[index - 1])
    }
}

val driverPackProjects = subprojects.filter {
    it.name.startsWith("ispf-driver-")
        && it.name != "ispf-driver-api"
        && it.name != "ispf-driver-ddk"
        && it.name != "ispf-driver-stub-kit"
}

/** Minimal packs for local bootRun, PR-fast, and most integration tests (issue #65). */
val devDriverPackProjectNames = listOf(
    "ispf-driver-virtual",
    "ispf-driver-mqtt",
    "ispf-driver-kafka",
    "ispf-driver-modbus",
    "ispf-driver-http",
    "ispf-driver-jdbc",
    "ispf-driver-email",
    "ispf-driver-sms",
    "ispf-driver-webhook",
    "ispf-driver-websocket",
    "ispf-driver-stomp",
    "ispf-driver-cwmp",
    "ispf-driver-flexible",
    "ispf-driver-gps-tracker",
    "ispf-driver-application",
)

val devDriverPackProjects = driverPackProjects.filter { it.name in devDriverPackProjectNames }

tasks.register("assembleAllDriverPacks") {
    group = "driver packs"
    description = "Assemble all ISPF driver pack directories"
    dependsOn(driverPackProjects.map { it.path + ":assembleDriverPack" })
}

tasks.register("assembleDevDriverPacks") {
    group = "driver packs"
    description = "Assemble dev/minimal driver packs (virtual, mqtt, modbus, http, вЂ¦)"
    dependsOn(devDriverPackProjects.map { it.path + ":assembleDriverPack" })
}

tasks.register("publishDdkApi") {
    group = "driver packs"
    description = "Publish ispf-core and ispf-driver-api to mavenLocal for a driver built outside this repository"
    dependsOn(":packages:ispf-core:publishToMavenLocal", ":packages:ispf-driver-api:publishToMavenLocal")
}

tasks.register<Sync>("syncAllDriverPacks") {
    group = "driver packs"
    description = "Copy all assembled driver packs to build/driver-packs"
    dependsOn("assembleAllDriverPacks")
    into(layout.buildDirectory.dir("driver-packs"))
    duplicatesStrategy = DuplicatesStrategy.INCLUDE
    driverPackProjects.forEach { project ->
        from(project.layout.buildDirectory.dir("driver-pack")) {
            include("**/*")
        }
    }
}

tasks.register<Sync>("syncDevDriverPacks") {
    group = "driver packs"
    description = "Copy dev/minimal driver packs to build/driver-packs (default for bootRun and tests)"
    dependsOn("assembleDevDriverPacks")
    doFirst {
        if (!driverPacksPrebuilt()) {
            delete(layout.buildDirectory.dir("driver-packs"))
        }
    }
    into(layout.buildDirectory.dir("driver-packs"))
    duplicatesStrategy = DuplicatesStrategy.INCLUDE
    devDriverPackProjects.forEach { project ->
        from(project.layout.buildDirectory.dir("driver-pack")) {
            include("**/*")
        }
    }
}

fun driverPacksPrebuilt(): Boolean {
    if (System.getenv("ISPF_DRIVER_PACKS_PREBUILT") != "true") return false
    val dir = layout.buildDirectory.dir("driver-packs").get().asFile
    return dir.isDirectory && dir.list()?.isNotEmpty() == true
}

tasks.register("ensureDevDriverPacks") {
    group = "driver packs"
    description = "Sync dev packs unless ISPF_DRIVER_PACKS_PREBUILT=true and build/driver-packs exists (CI cache)"
    onlyIf { !driverPacksPrebuilt() }
    dependsOn("syncDevDriverPacks")
}

tasks.register("ensureAllDriverPacks") {
    group = "driver packs"
    description = "Sync all packs unless ISPF_DRIVER_PACKS_PREBUILT=true and build/driver-packs exists (CI cache)"
    onlyIf { !driverPacksPrebuilt() }
    dependsOn("syncAllDriverPacks")
}

tasks.register("testDevDriverPacks") {
    group = "verification"
    description =
        "Unit-test the minimal/dev driver pack set (PR-fast driver-packs job); full protocol matrix is driver-interop"
    dependsOn(devDriverPackProjects.map { it.path + ":test" })
    dependsOn(":packages:ispf-driver-ddk:test")
}

val prFastBackendTestTasks = listOf(
    ":packages:ispf-core:test",
    ":packages:ispf-expression:test",
    ":packages:ispf-export-parquet:test",
    ":packages:ispf-persistence:test",
    ":packages:ispf-server-spi:test",
    ":packages:ispf-server-config:test",
    ":packages:ispf-license:test",
    ":packages:ispf-concurrent:test",
    ":packages:ispf-server-driver:test",
    ":packages:ispf-server-workflow:test",
    ":packages:ispf-plugin-blueprint:test",
    ":packages:ispf-plugin-workflow:test",
    ":packages:ispf-plugin-sim:test",
    ":packages:ispf-server:test",
    ":packages:ispf-ai-agent:test",
)

tasks.register("testPrFast") {
    group = "verification"
    description = "PR-fast backend slice вЂ” add -Dispf.test.skipLoad=true -Dispf.test.skipFederation=true -Dispf.driver.packs=dev"
    dependsOn(prFastBackendTestTasks)
}

tasks.register("coverageReport") {
    group = "verification"
    description = "JaCoCo XML+HTML reports for the PR-fast backend modules (run after testPrFast)"
    dependsOn(prFastBackendTestTasks.map { it.removeSuffix(":test") + ":jacocoTestReport" })
}

tasks.register("coverageVerify") {
    group = "verification"
    description = "Fail when a PR-fast module drops below its JaCoCo floor (coverageFloors); run after testPrFast"
    dependsOn(
        prFastBackendTestTasks
            .filter { coverageFloors.containsKey(it.removeSuffix(":test").substringAfterLast(':')) }
            .map { it.removeSuffix(":test") + ":jacocoTestCoverageVerification" },
    )
}

tasks.register("testNightlyBackend") {
    group = "verification"
    description = "Nightly backend module batch вЂ” add -Dispf.test.skipLoad=true -Dispf.driver.packs=dev (federation + load run separately)"
    dependsOn(prFastBackendTestTasks)
}

val contextPackScript = layout.projectDirectory.file("tools/ai-pack/build.py")
// Build output only. The committed copies under ai/context/generated and
// packages/ispf-ai-agent/.../context-pack.json are updated on main by the
// Context pack workflow, not by bootRun or a pull request.
val generatedContextPack = layout.buildDirectory.file("generated/ai/context-pack.json")

tasks.register<Exec>("buildContextPack") {
    group = "ai"
    description = "Build the AI context pack into build/generated (does not modify the committed JSON copies)"
    val python = listOf("python3", "python").firstOrNull { cmd ->
        try {
            providers.exec {
                if (org.gradle.internal.os.OperatingSystem.current().isWindows) {
                    commandLine("cmd", "/c", "where $cmd")
                } else {
                    commandLine("sh", "-c", "command -v $cmd")
                }
                isIgnoreExitValue = true
            }.result.get().exitValue == 0
        } catch (_: Exception) {
            false
        }
    } ?: if (org.gradle.internal.os.OperatingSystem.current().isWindows) "python" else "python3"
    commandLine(
        python,
        contextPackScript.asFile.absolutePath,
        "--output",
        generatedContextPack.get().asFile.absolutePath,
    )
    environment("ISPF_VERSION", version.toString())
    inputs.file(contextPackScript)
    inputs.file(layout.projectDirectory.file("tools/driver-readiness-audit.py"))
    inputs.file(layout.projectDirectory.file("gradle/driver-packs.json"))
    inputs.file(layout.projectDirectory.file("packages/ispf-server/src/main/java/com/ispf/server/application/script/FunctionScriptValidator.java"))
    inputs.file(layout.projectDirectory.file("packages/ispf-server/src/main/java/com/ispf/server/application/script/FunctionScriptEngine.java"))
    inputs.file(layout.projectDirectory.file("packages/ispf-server/src/main/java/com/ispf/server/application/bundle/BundleManifestValidator.java"))
    inputs.file(layout.projectDirectory.file("packages/ispf-server/src/main/java/com/ispf/server/application/bundle/ApplicationBundleDeployService.java"))
    inputs.file(layout.projectDirectory.file("packages/ispf-server/src/main/resources/schema/bundle.schema.json"))
    inputs.file(layout.projectDirectory.file("packages/ispf-server/src/main/resources/driver-pack/protocol-stub-ids.json"))
    inputs.file(layout.projectDirectory.file("packages/ispf-server-driver/src/main/java/com/ispf/server/driver/DriverProductionMatrix.java"))
    inputs.file(layout.projectDirectory.file("packages/ispf-server-driver/src/main/java/com/ispf/server/driver/DriverEvidenceRegistry.java"))
    inputs.file(layout.projectDirectory.file("apps/web-console/src/types/dashboard.ts"))
    inputs.file(layout.projectDirectory.file(".github/workflows/driver-interop.yml"))
    // driver-readiness-audit.py derives assurance labels from driver sources and loopback tests.
    inputs.files(
        fileTree(layout.projectDirectory.dir("packages")) {
            include("ispf-driver-*/src/main/java/**/*.java")
            include("ispf-driver-*/src/test/java/**/*Test.java")
        },
    )
    inputs.dir(layout.projectDirectory.dir("docs/en"))
    inputs.dir(layout.projectDirectory.dir("examples"))
    outputs.file(generatedContextPack)
}

tasks.register<Exec>("packageSimLibraryMarketplaceBundle") {
    group = "sim"
    description =
        "Inline all six examples/sim-libraries templates into marketplace-pack + local-catalog"
    workingDir = rootProject.projectDir
    commandLine("python3", "tools/sim-libraries/package_marketplace_bundle.py")
    inputs.files(
        fileTree(layout.projectDirectory.dir("examples/sim-libraries")) {
            include("*/sim-model.json")
        },
    )
    inputs.file(layout.projectDirectory.file("tools/sim-libraries/package_marketplace_bundle.py"))
    outputs.file(layout.projectDirectory.file("examples/sim-libraries/marketplace-pack/bundle.json"))
    outputs.file(layout.projectDirectory.file("examples/sim-libraries/marketplace-pack/listing.manifest.json"))
    outputs.file(
        layout.projectDirectory.file(
            "examples/sim-libraries/local-catalog/ispf-sim-library-templates/bundle.json"
        )
    )
}

tasks.register<Exec>("checkSimLibraryMarketplaceBundle") {
    group = "verification"
    description =
        "Fail if marketplace-pack / local-catalog artifacts are stale vs the six library templates"
    workingDir = rootProject.projectDir
    commandLine("python3", "tools/sim-libraries/package_marketplace_bundle.py", "--check")
    inputs.files(
        fileTree(layout.projectDirectory.dir("examples/sim-libraries")) {
            include("*/sim-model.json")
            include("marketplace-pack/bundle.json")
            include("marketplace-pack/listing.manifest.json")
            include("local-catalog/ispf-sim-library-templates/bundle.json")
            include("local-catalog/ispf-sim-library-templates/listing.manifest.json")
        },
    )
    inputs.file(layout.projectDirectory.file("tools/sim-libraries/package_marketplace_bundle.py"))
}
