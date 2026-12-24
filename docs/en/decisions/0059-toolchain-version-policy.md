# ADR-0059: Toolchain and dependency version policy

## Status

Accepted (2026-09-20)

## Context

The September 2026 code analysis flagged the stack as "bleeding edge": Spring Boot 4.1, Java 25, TypeScript 7.0, Vite 8, React 19, antd 6, Gradle 9.7. Symptoms already visible in the build:

- `build.gradle.kts` force-pins `protobuf-java` 4.37.1 (CEL vs OTel gencode), `kafka` 4.3.1 and a `netty-bom` for tests — each pin is a workaround for an upstream mismatch.
- `hadoop-common` 3.5.0 is pulled into `ispf-server` only for Parquet export; it is the single largest transitive dependency tree and CVE surface in the JAR.
- TypeScript 7.0 (Go compiler) ships no programmatic API, so `typescript-eslint` cannot run against it; the console needs the `@typescript/typescript6` side-by-side alias.
- No written rule tells contributors whether to take a major upgrade the week it ships or wait.

ISPF is a self-hosted industrial SCADA platform: operators expect long-lived installs, air-gapped upgrades and predictable JDK requirements.

## Decision

### 1. Two lanes

| Lane | Components | Policy |
|------|------------|--------|
| **Runtime contract** | JDK, Spring Boot major, PostgreSQL/TimescaleDB major, Node LTS for the console build | **N or N-1 LTS/GA**. A new major is adopted only after its first patch release (x.y.1+) *and* after the previous major has been supported in ISPF for at least one minor ISPF release. Documented in [getting-started](../getting-started.md) and the release notes. |
| **Build/dev tooling** | Gradle, Vite, Vitest, Playwright, ESLint, TypeScript | May track latest, provided `npm ci` / `./gradlew` on a clean machine works with the pinned lock files. Breakage is a CI failure, never an operator-visible one. |

### 2. JDK

- Supported runtime JDK: **25 (current)**; the previous LTS (21) is a build target only where explicitly needed (edge agent), otherwise dropped.
- JDK bump requires: JaCoCo, Byte Buddy/Mockito and Spring Boot support confirmed; `Dockerfile`, portable zip and `deploy/` updated in the same PR.

### 3. Pins are debt with an owner

Every `force(...)`, `extra["*.version"]`, `enforcedPlatform` or npm `overrides` entry must carry a comment with (a) the reason and (b) the upstream issue or release that lets us remove it. Nightly runs `./gradlew dependencyUpdates`-style reporting (Dependabot/Renovate already open PRs); the owner of a pin reviews it at each Spring Boot minor.

#### Pin registry

The registry below is the single list of live pins. A PR that adds a pin adds a row; a PR that removes the upstream cause removes the row. Owner = the area team that reviews Dependabot PRs for that package.

| Pin | Where | Why | Remove when | Owner | Re-check |
|-----|-------|-----|-------------|-------|----------|
| `protobuf-java(-util,-javalite)` **4.37.1** (`force`) | root `build.gradle.kts` | CEL 0.14+ gencode needs runtime ≥ gencode; Micrometer/OTel transitively bring 4.34.x | Micrometer OTLP + CEL both ship the same protobuf line in the Boot BOM | platform/core | each Spring Boot minor |
| `kafka.version` **4.4.0** (`extra`) + explicit `kafka-clients` / `embedded-kafka_2.13` 4.4.0 | `ispf-server`, `ispf-driver-kafka` | Boot BOM forces 4.2.1 → `CompressionType` CNFE against EmbeddedKafka 4.4.0 | Spring Boot BOM moves to Kafka 4.4+ | drivers/messaging | each Spring Boot minor |
| `netty-bom` **4.2.18.Final** (`enforcedPlatform`) | `ispf-driver-opcua(-server)`, `ispf-driver-mqtt`, `ispf-driver-sparkplug-b`, `ispf-driver-graph-db`, `ispf-server` tests | Milo 0.6.x and Moquette 0.17 declare Netty 4.1.x; the bom lifts those modules to the patched 4.2 line | Milo / Neo4j releases declare Netty ≥ 4.2.18 themselves; then drop the boms | drivers/OPC UA | quarterly |
| Netty **4.1.137.Final** / **4.2.18.Final** (`eachDependency`) | root `build.gradle.kts` | Dependabot GHSA on 4.1.13x (SNI, codec loops). Do not collapse 4.2 down to 4.1. `netty-tcnative` 2.0.x is left alone | parents declare patched Netty | platform/core | each Dependabot sweep |
| Moquette **0.17** (not 0.18.1) | MQTT / Sparkplug / server tests | GHSA wants 0.18.1; that version is a GitHub release only — Maven Central latest is 0.17. Test-only embedded broker | Central publishes ≥ 0.18.1 | drivers/messaging | each Dependabot sweep |
| `jackson-core/databind` **2.23.1** + `tools.jackson` **3.3.1** (`force` + `eachDependency` + Boot extras) | root `build.gradle.kts`, Boot modules | Dependabot GHSA on older Jackson 2 / 3 lines (token DoS, quadratic forward-refs) | Boot BOM manages patched Jackson 2 + 3 | platform/core | each Spring Boot patch |
| `log4j-api` **2.25.5** (`force`) | root `build.gradle.kts` | GHSA on encoding of non-finite floats in 2.13.1–2.25.4 | parents declare ≥ 2.25.5 | platform/core | each Dependabot sweep |
| Jetty **9.4.58.v20250814** / **12.0.12** (`eachDependency`) | root `build.gradle.kts` | GHSA request-smuggling / digest encoding / invalid URI on older 9.4 / 12.0.11. 9.4.x on Central is timestamped — 9.4.63 is not published | parents declare patched Jetty | platform/core | each Dependabot sweep |
| `commons-beanutils` **1.11.0** (`constraints`) | `ispf-export-parquet` | hadoop-common 3.5.0 transitively pulls an older, vulnerable line | hadoop-common ≥ 3.5.1 declares ≥ 1.11 | platform/historian | each hadoop bump |
| Tomcat **11.0.30** (`force` + `eachDependency` + `tomcat.version` extras) | root `build.gradle.kts`, `ispf-server`, `ispf-ai-agent` | Nightly Trivy gate found 11.0.26 (CVE-2026-118028, fixed in 11.0.29); keep embedded core, EL and WebSocket aligned with the 11.0.30 upgrade | Spring Boot BOM and transitive dependencies declare Tomcat ≥ 11.0.30 | platform/core | each Spring Boot patch |
| `bcprov/bcpkix/bcutil-jdk18on` **1.86** (`force`) | root `build.gradle.kts` | Eclipse Milo brings 1.78.1, hadoop-common brings 1.82 — CVE-2025-14813, CVE-2026-8763, CVE-2026-13506; crypto must resolve to one patched line | Milo and hadoop-common declare BC ≥ 1.85 | drivers/OPC UA + platform/historian | quarterly |
| `at.yawk.lz4:lz4-java` **1.11.3** (`force`) | root `build.gradle.kts` | kafka-clients 4.3.1 declares 1.10.2 (CVE-2026-59949) | kafka-clients declares ≥ 1.11.3 | drivers/messaging | each Kafka bump |
| `commons-configuration2` **2.15.1** (`force`) | root `build.gradle.kts` | hadoop-common 3.5.0 declares 2.10.1 (CVE-2026-45205) | hadoop-common ≥ 3.5.1 declares ≥ 2.15 | platform/historian | each hadoop bump |
| `snappy-java` **1.1.10.12** (`force`) | root `build.gradle.kts` | Resolved 1.1.10.7. GHSA-q233-g92q-qxp6 / GHSA-xqrx-qh46-34m7 / GHSA-gwq9-9ffj-mvrv, fixed in 1.1.10.9 | Hadoop / Parquet / Kafka declare ≥ 1.1.10.12 | platform/historian | each Dependabot sweep |
| `guava` **33.8.0-jre** (`force`) | root `build.gradle.kts` | hadoop-common 3.5.0 declares 33.4.8-jre (GHSA-xxph-c9ww-hj94, patched ≥ 33.7.2) | hadoop-common declares ≥ 33.8.0-jre | platform/historian | each hadoop bump |
| Kerby **2.1.2** (`force`, whole `org.apache.kerby` group) | root `build.gradle.kts` | hadoop-common 3.5.0 declares 2.0.3 (GHSA-x6vc-x4v4-hjhr on `kerby-asn1`) | hadoop-common declares Kerby ≥ 2.1.2 | platform/historian | each hadoop bump |
| `opentelemetry.version` **1.69.1** (`extra` + `force` + `eachDependency`) | root `build.gradle.kts` | Boot 4.2.1 BOM manages 1.68.0 (GHSA-ccrj-gw8r-854m, API ≤ 1.66.0) | Spring Boot BOM manages OpenTelemetry ≥ 1.69.1 | platform/core | each Spring Boot patch |
| `mariadb.version` **3.5.11** (`extra` + `force`) | root `build.gradle.kts` | Boot 4.1.2 BOM manages 3.5.10 (Dependabot #148–#151 / CVE-2026-119210, 119276, 119280, 119281) | Spring Boot BOM manages MariaDB Connector/J ≥ 3.5.11 | platform/core | each Spring Boot patch |
| npm `overrides` (`minimatch@^10` 11.0.1, `workbox-build` → `glob` 14.0.4, `deepmerge` 4.1.2) | `apps/web-console/package.json` | minimatch 10.2.x is GHSA-g3hv-75wg-m249 (no 10.x fix). glob 11 only matches minimatch `RegExp` portions, so workbox-build moves to glob 14, which understands minimatch 11 `Matcher`s. deepmerge 4.2.0–4.3.1 is GHSA-gcqx-w48m-w2h4 with no patched release; 4.1.2 is outside the affected range. Dev-only (`eslint`, `workbox-build`, `@rollup/plugin-node-resolve`) | minimatch 10 parents move to ≥ 11.0.1 and deepmerge publishes a fixed 4.x | web-console | each Dependabot sweep |
| `typescript` → `@typescript/typescript6` alias; `@typescript/native` = TS 7 | `apps/web-console/package.json` | `typescript-eslint` has no TS 7 API support yet (§5) | typescript-eslint supports TS 7 | web-console | each typescript-eslint major |
| npm `overrides` (`fast-uri` 3.1.8, `browserslist` 4.28.7, `baseline-browser-mapping` 2.11.0, `uuid` 11.1.1, `brace-expansion` 1.1.21/2.1.7/5.0.12) | `apps/web-console/package.json` | Dependabot GHSA stream (maplibre is a direct bump; these are transitive) | parents declare patched ranges | web-console | each Dependabot sweep |
| npm `overrides` (`postcss` 8.5.23, `source-map-js` 1.2.2) | `tools/symbol-import`, `tools/symbol-pack-isa` | PostCSS sourceMappingURL path traversal; source-map-js indexed-section event-loop DoS (GHSA-68fv-2mgg-jv7q) | vite/tsx declare patched postcss / source-map-js | tooling | each Dependabot sweep |
| npm `overrides` (`form-data` 4.0.6) | `tools/n8n-nodes-ispf` | n8n-workflow pins form-data 4.0.0 (GHSA-fjxv-7rqg-78g4 / GHSA-hmw2-7cc7-3qxx) | n8n-workflow declares form-data ≥ 4.0.6 | tooling | each n8n bump |

### 4. Heavy optional dependencies live in optional modules

A dependency that serves one feature and exceeds ~10 MB of transitive jars (Hadoop/Parquet, LibreOffice bridge, Cassandra driver, …) must sit in its own module or driver pack, wired via the existing pack/plugin mechanism and excluded from the default `bootJar`.

Done: **`ispf-export-parquet`** holds parquet-mr, Avro and hadoop-common. `ispf-server` sees only the `HistoryParquetExporter` SPI in `ispf-core` and discovers the module via `ServiceLoader`. It is included as `runtimeOnly` by default (no behaviour change) and dropped with `./gradlew bootJar -Pispf.exportParquet=false`; without it `GET …/history/export?format=parquet` returns **501** and the cold archive reports `skipped`. Next candidates: Cassandra `java-driver-core` (historian backend), POI (report rendering).

### 5. Frontend compiler split

`apps/web-console` keeps **TypeScript 7 for `tsc -b` and Vite** and **TypeScript 6 API (`@typescript/typescript6`) for ESLint** until `typescript-eslint` supports the TS 7.1+ API. The alias lives in `package.json` `devDependencies`; remove it when upstream catches up.

## Consequences

- Fewer surprise breakages for operators; upgrades to a new Boot/JDK major become a planned ISPF minor with a migration note.
- Slightly slower adoption of new language/framework features (typically one patch release).
- Existing pins become searchable technical debt with a removal condition instead of permanent config.
- `ispf-server` can be built without Parquet/Hadoop (`-Pispf.exportParquet=false`); default artifacts keep the module so existing deployments see no change.

## Related

- ADR-0022 driver production matrix (lab ≠ field honesty)
- [architecture](../architecture.md) § Stack
- Code analysis 2026-09 findings F-02, F-07
