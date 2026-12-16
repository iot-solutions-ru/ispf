# Архитектурные решения (ADR)

> **Статус:** Stable — Архитектурные решения. Метки зрелости: [../doc-status.md](../doc-status.md).

Русские переводы ADR в этой папке. Английские оригиналы: [../../en/decisions/](../../en/decisions/).

## Стиль

Инженерная запись — см. [../../en/decisions/readme.md](../../en/decisions/readme.md) (стиль и цепочки тем).

## Индекс

Полный список: файлы `NNNN-*.md` здесь и в [en/decisions/](../../en/decisions/).

| ID | Тема |
|----|------|
| [0039-unified-alarm-architecture](0039-unified-alarm-architecture.md) | Эволюция alert rule (`alert-rule-v1`) |
| [0040-unified-computations-ui](0040-unified-computations-ui.md) | Вкладка «Вычисления» |
| [0041-multi-tag-historian-computations](0041-multi-tag-historian-computations.md) | Historian binding rules (мультитег) |
| [0042-analytics-function-catalog](0042-analytics-function-catalog.md) | Каталог analytics-функций |
| [0043-unified-platform-ref](0043-unified-platform-ref.md) | Единый адресный язык PlatformRef |
| [0044-object-query](0044-object-query.md) | Object Query (OQ) |
| [0045-java-function-sandbox](0045-java-function-sandbox.md) | Песочница Java-функций (фаза 1) |
| [0046-nats-cluster-package](0046-nats-cluster-package.md) | NATS в `cluster` + TRANSIENT persist skip |
| [0047-custom-bpmn-subset-engine](0047-custom-bpmn-subset-engine.md) | Собственный subset BPMN (без Camunda) — **Accepted** |
| [0048-server-modularization-seams](0048-server-modularization-seams.md) | ObjectTreePort → AI-модуль → ObjectManager — **Accepted** |
| [0049-ot-automation-excellence](0049-ot-automation-excellence.md) | OT Automation Excellence (journal, AI-BPMN, analytics AI) — **Accepted** |
| [0050-manufacturing-patterns-as-solutions](0050-manufacturing-patterns-as-solutions.md) | Производственные паттерны как solution / marketplace configuration — **Accepted** |
| [0051-poka-yoke-constraints-over-guards](0051-poka-yoke-constraints-over-guards.md) | Предотвращение ошибок схемами и валидаторами вместо эвристик — **Accepted** |
| [0052-ispf-workflow-diagram-editor](0052-ispf-workflow-diagram-editor.md) | Редактор workflow-диаграмм ISPF — **Accepted** |
| [0053-ispf-template-filler](0053-ispf-template-filler.md) | ISPF Template Filler (POI) вместо YARG для spreadsheet — **Accepted** |
| [0054-hosted-ui-packs](0054-hosted-ui-packs.md) | Hosted UI packs (`/apps/<appId>/`) для SPA из marketplace — **Accepted** |
| [0055-cel-formal-verification-ai-gate](0055-cel-formal-verification-ai-gate.md) | Формальная верификация CEL как gate условий AI — **Accepted** |
| [0056-webauthn-idp-mfa](0056-webauthn-idp-mfa.md) | WebAuthn / OTP IdP как продолжение MFA (BL-194) — **Parked** |
| [0057-ot-trust-wave1-dnp3-poll-only](0057-ot-trust-wave1-dnp3-poll-only.md) | OT Trust Wave 1 — DNP3 остаётся PRODUCTION poll-only — **Accepted** |
| [0058-mixin-reevaluation-and-detach](0058-mixin-reevaluation-and-detach.md) | Opt-in reevaluation MIXIN + ownership-aware detach — **Accepted** |
| [0059-toolchain-version-policy](0059-toolchain-version-policy.md) | Политика версий тулчейна и зависимостей (N или N-1, пины с владельцами, тяжёлые зависимости в модулях) — **Accepted** |
| [0060-solution-authoring-constraints](0060-solution-authoring-constraints.md) | Constraints авторства solution (схема, хабы SINGLETON, W1–W6) — **Accepted** |
| [0061-high-rate-telemetry-history-defaults](0061-high-rate-telemetry-history-defaults.md) | Безопасные defaults истории high-rate телеметрии (MQTT / journal / previousValue) — **Accepted** |
| [0062-correlator-keyed-dispatch](0062-correlator-keyed-dispatch.md) | Полосы коррелятора по ключу, `REQUIRES_NEW` на коррелятор, async-действия, время события — **Accepted** |
| [0063-application-git-lifecycle](0063-application-git-lifecycle.md) | Git-вкладка APPLICATION: Connect/Status/Pull/Push→PR — **Accepted** |
| [0064-release-compatibility-lts](0064-release-compatibility-lts.md) | Релизы, совместимость, LTS; `formatVersion` bundle — **Accepted** |
| [0065-secrets-key-rotation](0065-secrets-key-rotation.md) | Envelope secrets-key (`ispf1.<kid>.…`), previous-key, re-encrypt — **Accepted** |
| [0066-security-model](0066-security-model.md) | Модель безопасности (auth, RBAC, tenancy, MEMBER ACL, secrets) — **Accepted** |
| [0068-backup-and-dr](0068-backup-and-dr.md) | Backup T1–T4 и RPO/RTO honesty — **Accepted** |
| [0069-cluster-consistency](0069-cluster-consistency.md) | Контракт консистентности кластера — **Accepted** |
| [0070-cluster-rolling-upgrade](0070-cluster-rolling-upgrade.md) | Cluster N→N+1 Wave 3 — **Accepted** |
| [0071-northbound-uns](0071-northbound-uns.md) | Northbound / UNS scope — **Accepted** |
| [0072-edge-fleet-rollout](0072-edge-fleet-rollout.md) | Edge / S&F / fleet lanes — **Accepted** |
| [0073-hosted-ui-pack-trust](0073-hosted-ui-pack-trust.md) | Доверие ui-pack (amends 0054) — **Accepted** |
| [0074-historian-quality-persistence](0074-historian-quality-persistence.md) | Quality в историке: jdbc + ClickHouse (TCK opt-in) — **Accepted**; Scylla experimental |
| [0075-observability-slo-otel](0075-observability-slo-otel.md) | SLO / OTel taxonomy — **Accepted** |
| [0076-external-secrets-providers](0076-external-secrets-providers.md) | KMS/HSM/Vault/GOST non-claims — **Accepted** |
| [0078-mssql-metadata-certification](0078-mssql-metadata-certification.md) | Сертификация метаданных MS SQL Server B1/B2/A-A (amends 0037) — **Accepted** (Prod Yes; licensed SKUs owner-extended; AG soak tech-debt) |
| [0079-mysql-metadata-certification](0079-mysql-metadata-certification.md) | Charter сертификации метаданных MySQL 8.x (amends 0037) — **Accepted** (B1 Prod Yes только на MySQL Community Server 8.4.x + MariaDB Connector/J, owner extension; opt-in single-engine B2 Prod Yes на той же ячейке, cluster по-прежнему refuse; остальные ячейки MySQL — **P-MYSQL-SKU-RERUN**; серверы MariaDB — refuse; TLS не сертифицирован, **P-MYSQL-TLS**) |
| [0080-oracle-metadata-certification](0080-oracle-metadata-certification.md) | Charter сертификации метаданных Oracle B1 (amends 0037) — **Accepted**; amended 2026-11-22: B1 Prod Yes на Oracle Database Free 23.26.x + `ojdbc17` от оператора, owner override; другие издания **P-ORACLE-SKU** |
| [0081-mssql-historian-switch-retention](0081-mssql-historian-switch-retention.md) | Месячный SWITCH retention историка MSSQL — **Accepted as design** (lab dry-run + confirm; staging DDL; JVM/schedule запрещены; capped Prod Yes B2 не использует это как product retention) |
| [0082-custom-des-sim-engine](0082-custom-des-sim-engine.md) | Собственное ядро DES (ISPF Sim) — **Accepted** (`SimObjectAccess`, `PlatformJobExecutor`, live-state только из дерева, запрет обходов) |
| [0083-sim-model-v1-format](0083-sim-model-v1-format.md) | Формат документа `sim-model-v1` — **Accepted** (`bindings`, `population`, `writeBack`, зеркала результатов на хабе) |

**Цепочки тем (порядок чтения):** [en/decisions/readme.md § Topic chains](../../en/decisions/readme.md#topic-chains-read-in-order).
