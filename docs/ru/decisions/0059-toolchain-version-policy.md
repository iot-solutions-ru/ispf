> **Язык:** перевод. Каноническая английская версия: [en/decisions/0059-toolchain-version-policy.md](../../en/decisions/0059-toolchain-version-policy.md).

# ADR-0059: Политика версий тулчейна и зависимостей

## Статус

Accepted (2026-09-20)

## Контекст

Анализ кода в сентябре 2026 отметил стек как «на самом краю»: Spring Boot 4.1, Java 25, TypeScript 7.0, Vite 8, React 19, antd 6, Gradle 9.7. Симптомы уже видны в сборке:

- `build.gradle.kts` принудительно фиксирует `protobuf-java` 4.37.1 (CEL vs OTel), `kafka` 4.3.1 и `netty-bom` для тестов — каждый пин обходит несовместимость upstream.
- `hadoop-common` 3.5.0 подтянут в `ispf-server` только ради экспорта Parquet — крупнейшее транзитивное дерево и поверхность CVE в JAR.
- TypeScript 7.0 (Go-компилятор) не имеет программного API, `typescript-eslint` с ним не работает; консоли нужен side-by-side алиас `@typescript/typescript6`.
- Нет письменного правила, брать ли новый мажор в неделю выхода или ждать.

ISPF — self-hosted промышленная SCADA: операторы ждут долгоживущих установок, air-gap обновлений и предсказуемых требований к JDK.

## Решение

### 1. Две полосы

| Полоса | Компоненты | Политика |
|--------|------------|----------|
| **Runtime-контракт** | JDK, мажор Spring Boot, мажор PostgreSQL/TimescaleDB, Node LTS для сборки консоли | **N или N-1 LTS/GA**. Новый мажор берётся только после первого патч-релиза (x.y.1+) *и* после того, как предыдущий мажор поддерживался в ISPF минимум один минорный релиз. Фиксируется в [getting-started](../getting-started.md) и release notes. |
| **Build/dev-тулинг** | Gradle, Vite, Vitest, Playwright, ESLint, TypeScript | Может идти по latest, если `npm ci` / `./gradlew` на чистой машине работает с зафиксированными lock-файлами. Поломка — падение CI, а не проблема оператора. |

### 2. JDK

- Поддерживаемый runtime JDK: **25 (текущий)**; предыдущий LTS (21) — только build-target там, где это явно нужно (edge agent), иначе не поддерживается.
- Смена JDK требует: подтверждённой поддержки JaCoCo, Byte Buddy/Mockito и Spring Boot; обновления `Dockerfile`, portable zip и `deploy/` в том же PR.

### 3. Пины — это долг с владельцем

Каждый `force(...)`, `extra["*.version"]`, `enforcedPlatform` или npm `overrides` обязан иметь комментарий: (а) причина, (б) upstream-issue или релиз, после которого пин можно снять. Владелец пина пересматривает его на каждом миноре Spring Boot.

#### Реестр пинов

Единственный список живых пинов. PR, добавляющий пин, добавляет строку; PR, убирающий upstream-причину, удаляет её. Владелец — команда области, которая ревьюит Dependabot-PR по этому пакету.

| Пин | Где | Зачем | Убрать, когда | Владелец | Пересмотр |
|-----|-----|-------|---------------|----------|-----------|
| `protobuf-java(-util,-javalite)` **4.37.1** (`force`) | корневой `build.gradle.kts` | CEL 0.14+ gencode требует runtime ≥ gencode; Micrometer/OTel транзитивно тянут 4.34.x | Micrometer OTLP и CEL в Boot BOM на одной линии protobuf | platform/core | каждый minor Spring Boot |
| `kafka.version` **4.4.0** (`extra`) + явные `kafka-clients` / `embedded-kafka_2.13` 4.4.0 | `ispf-server`, `ispf-driver-kafka` | Boot BOM форсит 4.2.1 → `CompressionType` CNFE против EmbeddedKafka 4.4.0 | Spring Boot BOM переходит на Kafka 4.4+ | drivers/messaging | каждый minor Spring Boot |
| `netty-bom` **4.2.18.Final** (`enforcedPlatform`) | `ispf-driver-opcua(-server)`, `ispf-driver-mqtt`, `ispf-driver-sparkplug-b`, `ispf-driver-graph-db`, тесты `ispf-server` | Milo 0.6.x и Moquette 0.17 объявляют Netty 4.1.x; bom поднимает эти модули на патченную линию 4.2 | релизы Milo / Neo4j сами объявят Netty ≥ 4.2.18; тогда убрать bom | drivers/OPC UA | ежеквартально |
| Netty **4.1.137.Final** / **4.2.18.Final** (`eachDependency`) | корневой `build.gradle.kts` | GHSA Dependabot на 4.1.13x (SNI, циклы codec). Линию 4.2 не опускаем до 4.1. `netty-tcnative` 2.0.x не трогаем | родители объявят патченный Netty | platform/core | каждый проход Dependabot |
| Moquette **0.17** (не 0.18.1) | тесты MQTT / Sparkplug / server | GHSA просит 0.18.1; это только GitHub Release — на Maven Central последний **0.17**. Брокер только в тестах | Central опубликует ≥ 0.18.1 | drivers/messaging | каждый проход Dependabot |
| `jackson-core/databind` **2.23.1** + `tools.jackson` **3.3.1** (`force` + `eachDependency` + extras Boot) | корневой `build.gradle.kts`, модули Boot | GHSA Dependabot на более старые линии Jackson 2 / 3 | Boot BOM будет вести патченный Jackson 2 + 3 | platform/core | каждый patch Spring Boot |
| `log4j-api` **2.25.5** (`force`) | корневой `build.gradle.kts` | GHSA на кодирование non-finite float в 2.13.1–2.25.4 | родители объявят ≥ 2.25.5 | platform/core | каждый проход Dependabot |
| Jetty **9.4.58.v20250814** / **12.0.12** (`eachDependency`) | корневой `build.gradle.kts` | GHSA request-smuggling / digest / invalid URI на старых 9.4 / 12.0.11. Линия 9.4 на Central с датой в версии — 9.4.63 не опубликован | родители объявят патченный Jetty | platform/core | каждый проход Dependabot |
| `commons-beanutils` **1.11.0** (`constraints`) | `ispf-export-parquet` | hadoop-common 3.5.0 транзитивно тянет старую уязвимую линию | hadoop-common ≥ 3.5.1 объявит ≥ 1.11 | platform/historian | каждый bump hadoop |
| Tomcat **11.0.30** (`force` + `eachDependency` + extras `tomcat.version`) | корневой `build.gradle.kts`, `ispf-server`, `ispf-ai-agent` | Ночной гейт Trivy обнаружил 11.0.26 (CVE-2026-118028, исправление в 11.0.29); версии embedded core, EL и WebSocket согласованы с обновлением до 11.0.30 | Spring Boot BOM и транзитивные зависимости объявят Tomcat ≥ 11.0.30 | platform/core | каждый patch Spring Boot |
| `bcprov/bcpkix/bcutil-jdk18on` **1.86** (`force`) | корневой `build.gradle.kts` | Eclipse Milo тянет 1.78.1, hadoop-common — 1.82; CVE-2025-14813, CVE-2026-8763, CVE-2026-13506; крипто должно резолвиться в одну патченную линию | Milo и hadoop-common объявят BC ≥ 1.85 | drivers/OPC UA + platform/historian | ежеквартально |
| `at.yawk.lz4:lz4-java` **1.11.3** (`force`) | корневой `build.gradle.kts` | kafka-clients 4.3.1 объявляет 1.10.2 (CVE-2026-59949) | kafka-clients объявит ≥ 1.11.3 | drivers/messaging | каждый bump Kafka |
| `commons-configuration2` **2.15.1** (`force`) | корневой `build.gradle.kts` | hadoop-common 3.5.0 объявляет 2.10.1 (CVE-2026-45205) | hadoop-common ≥ 3.5.1 объявит ≥ 2.15 | platform/historian | каждый bump hadoop |
| `snappy-java` **1.1.10.12** (`force`) | корневой `build.gradle.kts` | Резолвилось 1.1.10.7. GHSA-q233-g92q-qxp6 / GHSA-xqrx-qh46-34m7 / GHSA-gwq9-9ffj-mvrv, исправлено в 1.1.10.9 | Hadoop / Parquet / Kafka объявят ≥ 1.1.10.12 | platform/historian | каждый проход Dependabot |
| `guava` **33.8.0-jre** (`force`) | корневой `build.gradle.kts` | hadoop-common 3.5.0 объявляет 33.4.8-jre (GHSA-xxph-c9ww-hj94, патч ≥ 33.7.2) | hadoop-common объявит ≥ 33.8.0-jre | platform/historian | каждый bump hadoop |
| Kerby **2.1.2** (`force`, вся группа `org.apache.kerby`) | корневой `build.gradle.kts` | hadoop-common 3.5.0 объявляет 2.0.3 (GHSA-x6vc-x4v4-hjhr на `kerby-asn1`) | hadoop-common объявит Kerby ≥ 2.1.2 | platform/historian | каждый bump hadoop |
| `opentelemetry.version` **1.69.1** (`extra` + `force` + `eachDependency`) | корневой `build.gradle.kts` | Boot 4.2.1 BOM ведёт 1.68.0 (GHSA-ccrj-gw8r-854m, API ≤ 1.66.0) | Spring Boot BOM перейдёт на OpenTelemetry ≥ 1.69.1 | platform/core | каждый patch Spring Boot |
| `mariadb.version` **3.5.11** (`extra` + `force`) | корневой `build.gradle.kts` | Boot 4.1.2 BOM ведёт 3.5.10 (Dependabot #148–#151 / CVE-2026-119210, 119276, 119280, 119281) | Spring Boot BOM перейдёт на MariaDB Connector/J ≥ 3.5.11 | platform/core | каждый patch Spring Boot |
| npm `overrides` (`minimatch@^10` 11.0.1, `workbox-build` → `glob` 14.0.4, `deepmerge` 4.1.2) | `apps/web-console/package.json` | minimatch 10.2.x — GHSA-g3hv-75wg-m249 (фикса в 10.x нет). glob 11 совпадает только с `RegExp`-частями minimatch, поэтому workbox-build переведён на glob 14, который понимает `Matcher` из minimatch 11. deepmerge 4.2.0–4.3.1 — GHSA-gcqx-w48m-w2h4, патч-релиза нет; 4.1.2 вне уязвимого диапазона. Только dev (`eslint`, `workbox-build`, `@rollup/plugin-node-resolve`) | родители minimatch 10 перейдут на ≥ 11.0.1, а deepmerge опубликует исправленный 4.x | web-console | каждый проход Dependabot |
| `typescript` → алиас `@typescript/typescript6`; `@typescript/native` = TS 7 | `apps/web-console/package.json` | у `typescript-eslint` нет поддержки API TS 7 (§5) | typescript-eslint поддержит TS 7 | web-console | каждый major typescript-eslint |
| npm `overrides` (`fast-uri` 3.1.8, `browserslist` 4.28.7, `baseline-browser-mapping` 2.11.0, `uuid` 11.1.1, `brace-expansion` 1.1.21/2.1.7/5.0.12) | `apps/web-console/package.json` | поток GHSA Dependabot (maplibre — прямой bump; остальное транзитивно) | родители объявят патченные диапазоны | web-console | каждый проход Dependabot |
| npm `overrides` (`postcss` 8.5.23, `source-map-js` 1.2.2) | `tools/symbol-import`, `tools/symbol-pack-isa` | path traversal sourceMappingURL; DoS indexed-section в source-map-js (GHSA-68fv-2mgg-jv7q) | vite/tsx объявят патченные postcss / source-map-js | tooling | каждый проход Dependabot |
| npm `overrides` (`form-data` 4.0.6) | `tools/n8n-nodes-ispf` | n8n-workflow пинит form-data 4.0.0 (GHSA-fjxv-7rqg-78g4 / GHSA-hmw2-7cc7-3qxx) | n8n-workflow объявит form-data ≥ 4.0.6 | tooling | каждый bump n8n |
### 4. Тяжёлые опциональные зависимости — в отдельные модули

Зависимость, обслуживающая одну фичу и превышающая ~10 МБ транзитивных jar (Hadoop/Parquet, LibreOffice bridge, Cassandra driver, …), живёт в собственном модуле или driver pack, подключается через существующий механизм паков/плагинов и исключается из дефолтного `bootJar`. Сделано: **`ispf-export-parquet`** держит parquet-mr, Avro и hadoop-common. `ispf-server` видит только SPI `HistoryParquetExporter` из `ispf-core` и находит модуль через `ServiceLoader`. По умолчанию модуль включён как `runtimeOnly` (поведение не меняется); `./gradlew bootJar -Pispf.exportParquet=false` собирает сервер без него — тогда `GET …/history/export?format=parquet` отвечает **501**, а cold archive возвращает `skipped`. Следующие кандидаты: Cassandra `java-driver-core`, POI.

### 5. Разделение компилятора фронтенда

`apps/web-console` использует **TypeScript 7 для `tsc -b` и Vite** и **API TypeScript 6 (`@typescript/typescript6`) для ESLint**, пока `typescript-eslint` не поддержит API TS 7.1+. Алиас живёт в `devDependencies`; снять после выхода поддержки upstream.

## Последствия

- Меньше неожиданных поломок у операторов; переход на новый мажор Boot/JDK становится плановым минором ISPF с миграционной заметкой.
- Чуть более медленное принятие новых возможностей языка/фреймворка (обычно один патч-релиз).
- Существующие пины становятся видимым техдолгом с условием снятия, а не постоянной конфигурацией.
- `bootJar` `ispf-server` уменьшится после вынесения Parquet (отдельная задача).

## Связанные

- ADR-0022 матрица зрелости драйверов (lab ≠ field)
- [architecture](../architecture.md) § Stack
- Анализ кода 2026-09, находки F-02, F-07
