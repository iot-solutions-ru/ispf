> **Язык:** русская версия. Канонический английский: [en/known-limitations.md](../en/known-limitations.md).

# Известные ограничения

> **Статус:** Stable — страница честных границ. Теги: [doc-status.md](doc-status.md).

Инженерные границы: что настраивается на площадке, что в планах и что ждёт запроса заказчика. Если сервер не стартует, вход не проходит или демо-датчик молчит, сначала откройте [Если первая сессия не завелась](troubleshooting.md). Эту страницу читайте вместе со [сравнением с аналогами](competitive-scorecard.md) и [доской отложенных задач](parked-backlog.md).

Политика: [roadmap — качество вместо фич](roadmap.md#политика-исполнения--качество-вместо-фич).

Короткие идентификаторы в таблице паузы (`P-OT`, `P-WEBAUTHN` и остальные) — подписи строк на этой доске, чтобы следующая задача нашла ту же строку.

## На ноутбуке для оценки

| Это есть | Этого нет |
|----------|-----------|
| Архив, контейнер и `bootRun` загружают короткий набор драйверов (`virtual`, `modbus`, `mqtt`, `http`, `jdbc` и остальные из этого набора) | OPC UA, SNMP и остальные 160+ протоколов |
| Встроенный AI-агент видит **загруженные** драйверы (и пишет об этом, если в pack каталог больше) | Ответ, который выдумывает полный список 160+ на ноутбуке без этих пакетов |
| Локальный профиль: встроенный H2 и учётные записи `admin` / `admin`, `developer` / `developer`, `operator` / `operator` | Эти пароли на сервере `prod` или с OIDC. Смените их до того, как машина станет доступна в сети |
| История на ноутбуке — эта локальная база | Кластер ClickHouse, который создаёт ISPF, или вторая копия буфера историка на другом узле ISPF |
| Relational core на PostgreSQL, H2 local или MSSQL **B1 + B2 + A-A** (Prod Yes; licensed SKUs owner-extended). См. EN [known-limitations](../en/known-limitations.md), [A-A](../en/mssql-aa-sku-promotion-checklist.md) | Бессрочная лицензия *из* Evaluation trial, product `SWITCH`, 10 лет raw, ≤20 с plant-wide, завершённый AG soak (tech-debt), Oracle ([0078](decisions/0078-mssql-metadata-certification.md)) |
| MySQL Community Server 8.4.x **B1 metadata — Prod Yes** под B1 fences и opt-in **B2 single-engine — Prod Yes** (`ISPF_MYSQL_SINGLE_ENGINE=true`: JDBC history и journal в той же базе, retention `DELETE` с потолком 90 дней по умолчанию); **A-A — Prod Yes** с single-engine + cluster (NATS обязателен; soak — **P-MYSQL-AA-SOAK**); клиент только MariaDB Connector/J, `jdbc:mysql://…?permitMysqlScheme=true` ([B1](../en/mysql-sku-promotion-checklist.md), [B2](../en/mysql-b2-sku-promotion-checklist.md), [A-A](../en/mysql-aa-sku-promotion-checklist.md)) | Prod Yes на MySQL Enterprise, HeatWave, RDS / Aurora, Azure Database for MySQL и любой другой non-Community ячейке (**P-MYSQL-SKU-RERUN**); cluster без single-engine; завершённый многочасовой soak A-A; row isolation и dual-write на MySQL; JDBC history/journal без флага single-engine; rollups, партиции и файловый буфер для historian на MySQL; MariaDB как `ISPF_DB`; любой другой JDBC-клиент MySQL; TLS на соединении MySQL `ISPF_DB` (обязанность оператора, gate не проходил — **P-MYSQL-TLS**); полный паритет SQL с PostgreSQL вне путей gate и MySQL TCK (**P-MYSQL-PG-SQL**) ([0079](decisions/0079-mysql-metadata-certification.md)) |
| Oracle Database Free 23.26.x **B1 metadata — Prod Yes** на Oracle Database Free под B1 fences, с JDBC-драйвером Oracle, который вы добавляете сами (`ojdbc17` через `loader.path`; [checklist](../en/oracle-sku-promotion-checklist.md)) | JDBC-драйвер Oracle в составе ISPF, Prod Yes Oracle на любой named-редакции (Free ≠ Enterprise Edition; **P-ORACLE-SKU**), прогон на 19c, Hibernate `ddl-auto=validate` на Oracle, `''` как текст (Oracle хранит `NULL`), JDBC history/journal, cluster и row isolation на Oracle ([0080](decisions/0080-oracle-metadata-certification.md)) |
| App SQL-схемы / `search_path` на PostgreSQL | Переключение per-app schema на MSSQL, MySQL или Oracle (`ApplicationSchemaSession`) — **не поддерживается**, fail-closed ([0078](decisions/0078-mssql-metadata-certification.md), [0079](decisions/0079-mysql-metadata-certification.md), [0080](decisions/0080-oracle-metadata-certification.md)) |
| PG-скрипты solution `exec` / `ON CONFLICT` против `ISPF_DB` | Те же скрипты на MSSQL, MySQL или Oracle metadata — **не поддерживаются**; внешний `DATA_SOURCE` или dialect-safe SQL |
| Дисковый буфер перед единственным хранилищем ClickHouse есть и выключен | Буфер сам не включается и не работает для JDBC и двойной записи |
| `ispf validate` предупреждает, если логика лежит на `DEVICE` | `--strict` и каталог marketplace такой бандл не примут |
| Одноразовые коды TOTP для входа можно включить | WebAuthn и ключи доступа как способ входа |

---

## Значения по умолчанию

| Тема | Как есть на самом деле |
|------|------------------------|
| Учётные данные по умолчанию | Демо и быстрый старт могут использовать `admin` / `admin`. **Смените до любого выхода в сеть** — [безопасность](security.md), [развёртывание](deployment.md). |
| Неподписанные бандлы / выключенный RBAC / источники WebSocket `*` | `dev` и профиль по умолчанию обычно только **предупреждают**. `application-prod.yml` ставит `ispf.security.strict-startup=true` (отказ старта при выключенном RBAC, отладочном заголовке роли, WebSocket `*` и при `require-signed-bundles=true` без открытого ключа). `local` и `test` пропускают обычные проверки (нет предупреждения про RBAC, заголовок роли, источники WebSocket и неподписанные пакеты; `strict-startup` не отказывает в запуске). `require-signed-bundles=true` с пустым открытым ключом на `local` и `test` всё равно пишет предупреждение и не останавливает запуск. Docker, Helm и VPS на профиле `local` должны уйти с `local` (например `prod`, либо профиль не `local` плюс `ISPF_SECURITY_STRICT_STARTUP=true`), иначе остальные строгие проверки не сработают. Неподписанные бандлы остаются предупреждением, пока не задано `require-signed-bundles=true`. Таблица точек входа: [развёртывание](deployment.md#отгруженные-entrypoint-и-профили). |
| Функции на Java | Держите `ISPF_FUNCTION_JAVA_ENABLED=false`, пока не принимаете пробелы песочницы ([ADR-0045](decisions/0045-java-function-sandbox.md)). |

---

## Историк

| Утверждение | Статус |
|-------------|--------|
| JDBC, догонка двойной записи и единственное хранилище ClickHouse | **Отгружено** — [история переменных](variable-history.md), [ADR-0035](decisions/0035-historian-dual-write.md) |
| Локальный дисковый буфер перед единственным ClickHouse (`ispf.variable-history.spool`) | **Отгружено**, **выключен по умолчанию** — [история переменных](variable-history.md) § Disk spool. Это не файловый буфер MSSQL (`ISPF_MSSQL_JDBC_BUFFER`, тоже выключен) |
| Датчики догонки двойной записи и лабораторные правила Prometheus | **Отгружено** — `…catchup.ranges` / `.oldest_age_ms` (возраст незакрытого диапазона по часам сэмпла) / `.wal_bytes`. Это не ряд отставания ClickHouse от PostgreSQL ([ADR-0035](decisions/0035-historian-dual-write.md)) |
| Настоящая метрика отставания ClickHouse от основной базы | **Открыта** — не читать `oldest_age_ms` как отставание ClickHouse |
| Вторая копия буфера историка на другом узле ISPF до приёма | **Отложено** — не делать без явной просьбы |
| ISPF создаёт или ведёт кластер ClickHouse | **Отложено** — репликацией ClickHouse владеет оператор |
| `quality` у Parquet и Cassandra/Scylla наравне с основными хранилищами | **Пробел / опыт** — [ADR-0074](decisions/0074-historian-quality-persistence.md) |

---

## Безопасность

| Утверждение | Статус |
|-------------|--------|
| Одноразовые коды TOTP для входа | **Готово** |
| WebAuthn, ключи доступа, одноразовые коды у поставщика идентификации | **На паузе** — [ADR-0056](decisions/0056-webauthn-idp-mfa.md), [доска паузы](parked-backlog.md) **P-WEBAUTHN** |
| Внешний KMS, HSM, Vault, ГОСТ | **Не заявлено**, пока нет именного тендера — [ADR-0076](decisions/0076-external-secrets-providers.md) |
| Отчёт стороннего теста на проникновение | **На паузе** — пакет для исполнителя готов; [доска паузы](parked-backlog.md) **P-PENTEST** |
| Cosign на хосте заказчика и отдельный origin ui-pack | Лабораторная оснастка — не сданный хост заказчика — [согласование ADR](adr-tension-resolution.md), [ADR-0073](decisions/0073-hosted-ui-pack-trust.md) |

---

## Площадка и интеграции (на паузе)

Снимать с паузы только с **названной** площадкой, заказчиком или поставщиком:

| Идентификатор | Что на паузе |
|---------------|--------------|
| **P-OT** | Площадочные прогоны OT Trust: лабораторный прогон остановлен 14.09.2026; прогон на объекте — по запросу заказчика |
| **P-HMI-FIELD** | Планшет на площадке и выдержка без сети |
| **P-ERP** | Живой коннектор ERP — каталог имитации может уже быть |
| **P-BPMN** | Глубина BPMN/DMN дальше заморозки [ADR-0047](decisions/0047-custom-bpmn-subset-engine.md) |
| **P-WEBAUTHN** | WebAuthn и MFA у поставщика идентификации |
| **P-PENTEST** | Заказной тест на проникновение и повторная проверка |
| **P-MYSQL-SKU-RERUN** | Повтор checklist MySQL (B1 и B2) на каждой named Enterprise / managed / non-Community ячейке |
| **P-MYSQL-TLS** | Повтор gate MySQL (B1 и B2) по TLS; TLS — обязанность оператора, не сертифицирован |
| **P-MYSQL-PG-SQL** | Проверить остальной JDBC SQL на PG-only конструкции на MySQL; найденные при подписи (отчёты через очередь задач, platform metrics, триггеры SQL-binding) исправлены |
| **P-MYSQL-AA-SOAK** | Dual-JVM chaos soak и failover под нагрузкой для MySQL A-A; Prod Yes (A-A) подписан, NATS обязателен |
| **P-ORACLE-SKU** | Checklist Oracle на named-редакции, не Free (19c или 23ai/26ai), до любого Prod Yes |

Доска: [parked-backlog](parked-backlog.md).

---

## OT и драйверы

| Утверждение | Статус |
|-------------|--------|
| DNP3 | **PRODUCTION** `POLL` + `WRITE` — защёлка CROB `g12v1` и аналоговый float `g41v3` (по умолчанию direct operate; необязательно `commandMode=sbo`). Импульс, trip-close и полный профиль управления **не** сделаны. `BINARY_INPUT`, `ANALOG_INPUT` и `COUNTER` остаются только чтением — [ADR-0057](decisions/0057-ot-trust-wave1-dnp3-poll-only.md), обновление 2026-11-11 |
| `opc-da` / `opc-bridge` | Оболочки **BETA** |

---

## Авторство и сдача

| Тема | Как есть на самом деле |
|------|------------------------|
| Логика на `ObjectType.DEVICE` | При авторстве по умолчанию **предупреждение**. Сдача, `--strict` и marketplace — **ошибка** — [частые ошибки](anti-patterns.md), [ADR-0060](decisions/0060-solution-authoring-constraints.md) |
| Тяжёлые выражения в виджетах | Предупреждение бандла `HEAVY_WIDGET_EXPRESSION` |
| Отраслевой интерфейс оператора в этом репозитории | Отраслевые приложения сдаются как **ui-pack** и BFF, не как страницы внутри `apps/web-console` — [внешний интерфейс](external-ide.md) |

---

## Доказательства DR и кластера

| Тема | Как есть на самом деле |
|------|------------------------|
| Уровни резервного копирования и DR | Описаны в [ADR-0068](decisions/0068-backup-and-dr.md). Лабораторная тренировка дампа и восстановления T2 есть (`deploy/tools/dr-restore-drill.sh`, [материалы](../evidence/dr-restore/README.md)). Площадочный DR заказчика настраивается по запросу |
| Два владельца в кластере и нагрузка федерации | Кластер (горячий резерв 1+1 и active-active на нескольких узлах) подтверждён на стенде. Артефакты стенда — на странице [кластера](cluster.md). В CI проверяется исключительность аренды JDBC (`DriverOwnershipServiceTest`, `ClusterFailoverIntegrationTest`). [ADR-0069](decisions/0069-cluster-consistency.md) отдельно фиксирует: эта проверка про аренду, а не про трассу двойного ввода-вывода на нескольких узлах. Нагрузочный прогон федерации от 10 узлов — в планах |

---

## Связанное

- [Если первая сессия не завелась](troubleshooting.md)
- [Сравнение с аналогами](competitive-scorecard.md)
- [Доска паузы](parked-backlog.md)
- [Согласование ADR](adr-tension-resolution.md)
- [Частые ошибки при проектировании](anti-patterns.md)
