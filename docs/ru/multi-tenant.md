> **Язык:** русская версия. Английский оригинал: [en/multi-tenant.md](../en/multi-tenant.md).

# Мультитенантность (BL-125, BL-126, BL-155)

> **Статус:** Stable — логическое разделение деревьев по тенантам в одном экземпляре ISPF. Метки зрелости: [doc-status.md](doc-status.md).

Логическое разделение деревьев объектов по тенантам в одном экземпляре ISPF: у каждой клиентской ветки свой локальный владелец **tenant-admin**.

Контракт модели безопасности (правила tenancy и таблица честности заявлений): [ADR-0066](decisions/0066-security-model.md).

## Акторы

| Актор | Роль | `tenant_id` | Возможности |
|-------|------|-------------|-------------|
| Platform ops | `admin` | **NULL** (обязательно) | Создание/удаление тенантов, глобальная безопасность, видит всё. Только global admin обходит `TenantScopeService`. |
| Локальный админ тенанта | `tenant-admin` | обязателен | Полный владелец `root.tenant.{id}.*`: CRUD в ветке, пользователи/роли тенанта, квоты/usage. **Нельзя** создавать тенанты, видеть чужие, ходить в глобальное поддерево `root.platform.*` (собственный `root.platform.*` — виртуальный вид своей ветки), управлять приложениями и каталогом чертежей, выдавать глобальный `admin`. |
| Пользователь тенанта | `operator` / `developer` / custom | обязателен | Ветка тенанта + ACL |

**Критическое правило:** роль `admin` при ненулевом `tenant_id` **запрещена**. Global admin всегда с `tenant_id` NULL. `tenant-admin` никогда не обходит tenant scope.

## Структура путей

```text
root
├── root.platform                    ← shared / default (legacy; global admin)
└── root.tenant
    └── root.tenant.acme
        └── root.tenant.acme.platform   ← базовый каталог (как у global platform)
            ├── .security / .users / .roles
            ├── .devices, .alert-rules, .operator-apps
            ├── .dashboards, .mimics, blueprints, .reports
            ├── .correlators, .workflows, .queries, .event-filters, .process-programs
            ├── .schedules, .data-sources, .bindings, .migrations
            └── .applications, .instances
            (MES / marketplace не пресидятся — тенант ставит решения сам)
```

**Принцип:** путь объекта — стабильный идентификатор namespace; тенант не привязан к HTTP-хосту.

**Канонические и виртуальные пути.** Хранилище, база данных и глобальный администратор работают с каноническими путями `root.tenant.{id}.platform.*`. Учётная запись арендатора видит те же объекты как `root.platform.*` (виртуальный корень): пути в запросе разворачиваются в её каноническую ветку, пути в ответе сворачиваются обратно. Поэтому для арендатора `root.platform.*` никогда не означает глобальное поддерево платформы, а канонический путь своей ветки указывает на тот же объект, что и виртуальный.

## Создание тенанта + локальный админ

```http
POST /api/v1/tenants
Authorization: Bearer <global-admin-token>
Content-Type: application/json

{
  "tenantId": "acme",
  "displayName": "Acme Corp",
  "enabled": true,
  "adminUsername": "acme-admin",
  "adminPassword": "change-me",
  "adminDisplayName": "Acme Admin"
}
```

По умолчанию: `adminUsername` = `{tenantId}-admin`, пароль генерируется. В ответе — **одноразовые** `adminUsername` и `adminPassword`. Bootstrap: дерево platform, `security/users/roles`, пользователь `tenant-admin` с `tenant_id`, OWNER ACL на `root.tenant.{id}` (+ EDITOR для operator/developer).

## API

| Метод | Путь | Кто | Описание |
|--------|------|-----|----------|
| GET | `/api/v1/tenants` | global `admin` | Список |
| POST | `/api/v1/tenants` | global `admin` | Создать + bootstrap + local admin |
| GET | `/api/v1/tenants/{tenantId}` | global `admin` или свой `tenant-admin` | Карточка |
| DELETE | `/api/v1/tenants/{tenantId}` | global `admin` | Удалить |
| PUT | `/api/v1/tenants/{tenantId}/users/{username}` | global `admin` | Назначить tenant |
| PUT | `/api/v1/tenants/{tenantId}/quotas` | global `admin` или свой `tenant-admin` | Квоты |
| GET | `/api/v1/tenants/{tenantId}/usage` | global `admin` или свой `tenant-admin` | Usage |
| `/**` | `/api/v1/security/users/**`, `/roles/**` | `admin` или `tenant-admin` | Скоуп в сервисах |

Cluster / license / federation / audit — только global admin.

## Изоляция

Пользователь с `tenant_id` без global `admin`:

- **Storage** остаётся `root.tenant.{id}.platform.*`
- **Sole-tenant / white-label API:** запросы и ответы используют `root` / `root.platform.*` как единственный мир (`TenantVirtualRoot`). Узлы `root.tenant` / `root.tenant.{id}` скрыты.
- **Видимость:** разрешаются только `root` и `root.tenant.{id}.platform.*`. Канонические пути другого арендатора, глобальное поддерево платформы, узлы `root.tenant` / `root.tenant.{id}`, некорректные пути и поиск чужого объекта по id отклоняются (`403` для пути из запроса, `404` для поиска по id); ответ не содержит данных цели. Правило находится в самом дереве объектов (`ObjectTreeTenantContext`, `ObjectTree`), поэтому его наследуют все API, инструменты агента и MCP-сервер.
- Запись вне своей platform-ветки (включая чужие canonical-пути) запрещена
- Шаблоны ролей: префиксы `root.platform.*` → `root.tenant.{id}.platform.*`
- **Пользователи и роли:** администратор арендатора управляет только пользователями и ролями своего арендатора; удаление пользователя или роли через `DELETE /api/v1/objects/by-path` проходит ту же проверку.
- **Фоновая работа** (правила тревог, привязки, корреляторы, фильтры событий, расписания, workflow и их триггеры, аналитика, задания, шелвинг тревог) выполняется в контексте арендатора, которому принадлежит объект, поэтому правило арендатора не читает и не пишет чужую ветку.
- History/events/WebSocket — тот же expand/collapse. Рукопожатие WebSocket определяет арендатора так же, как HTTP-запрос, включая claim OIDC (`ispf.tenant.oidc-tenant-claim`); подписки вне своей ветки ничего не доставляют.
- **Учётные записи без арендатора:** как только существует хотя бы один арендатор, аутентифицированная учётная запись, которая не является глобальным `admin` и не назначена арендатору, получает `403` («Tenant assignment required») на любой запрос, кроме `/api/v1/auth/**`, `/api/v1/info` и `/actuator/**`; если каталог арендаторов недоступен, ответ — `503`. До создания первого арендатора установка с одним арендатором работает как раньше.

Global `admin` видит **canonical** пути без rewrite. `tenant-admin` — OWNER в своей ветке.

## Ресурсы уровня платформы

Часть ресурсов не относится к данным арендатора и управляется только учётными записями платформы:

- **Приложения** — `/api/v1/applications/**`, инструменты агента для приложений, импорт пакета (`POST /api/v1/platform/packages/import`, инструменты агента `import_package` / `deploy_step_import`) и установка решения из каталога отвечают арендатору `403`; проверка выполняется до сохранения снимка пакета. SQL приложения (миграции, начальные данные, SQL-привязки, отчёты приложения, SQL в script-функциях) выполняется под отдельной учётной записью базы данных `ispf_app_<schema>`, которой принадлежит только схема приложения; `ispf.applications.sql-isolation.mode` — `auto` (по умолчанию; переход на соединение платформы с предупреждением только пока нет ни одного арендатора), `required` или `off`. Заметки по обновлению: [release-upgrade](release-upgrade.md#3-обновление-платформы-учётные-записи-базы-данных-для-sql-приложений-postgresql).
- **Каталог чертежей** — общий, изменяют его только учётные записи платформы (создание, изменение и удаление от арендатора — `403`). Параметр `ownerTenantId` ограничивает чертёж одним арендатором; другие арендаторы его не видят, не применяют, не создают по нему объекты и не наследуют от него, а его id или имя отвечает `404`.
- **Операции установки** — арендаторы, федерация, аудит, кластер, резервные копии, обновление, runtime-настройки, метрики и лицензия остаются только для глобального администратора.

## Записи платформы, принадлежащие арендатору

Часть записей хранится в общих таблицах платформы, а не в дереве объектов. В них указан арендатор-владелец:

- **Устаревшие расписания** (`/api/v1/schedules`) и **наборы изменений** (`/api/v1/platform/change-sets`) хранят `tenant_id` (пусто — платформа). Учётная запись арендатора видит, читает и применяет только свои записи; глобальный администратор видит все. `scheduleId`, уже занятый другим владельцем, отвечает `409`. Расписание арендатора выполняет действие в области этого арендатора с обычными проверками (не как доверенный системный код), набор изменений арендатора применяет операции в области этого арендатора. Записи, созданные до обновления, принадлежат платформе.
- **Документы операторских приложений и сессии операторского агента** привязаны к идентификатору приложения с префиксом арендатора. Арендатор обращается к своим операторским приложениям по локальному id; приложение другого арендатора отвечает `404`.
- **Экземпляры workflow** — захват, завершение пользовательской задачи, сигналы, сообщения и таймеры сначала проверяют, что workflow экземпляра виден вызывающему, и только потом загружают экземпляр; экземпляр вне области вызывающего отвечает `404`, как отсутствующий.

## Автоматическая матрица изоляции

`CrossTenantMatrixTest` (`packages/ispf-server`, запускается вместе с backend-тестами) проверяет правила выше на каждой сборке. Во время теста он читает зарегистрированные в Spring маршруты, конечные точки WebSocket, типы сообщений `/ws/objects` и инструменты MCP, создаёт арендаторов A и B с учётными записями tenant-admin, developer и operator и набор ресурсов B, после чего вызывает каждую поверхность от каждой роли A с идентификаторами B. Сборка падает, если ответ содержит данные B, изменилось состояние B или приложения, развёрнутого администратором платформы, запись в адрес B принята, маршрут уровня платформы ответил не `403`, учётная запись без арендатора не отклонена или арендатор B затем прочитал то, что записал A. Контрольный прогон от администратора платформы проверяет, что пробы вообще доходят до ресурсов B.

Новый маршрут, конечная точка или инструмент проверяется без правки теста. Если матрица не может направить его на арендатора B или ожидаемый ответ не «отказ без данных B», добавьте запись с причиной в `packages/ispf-server/src/test/resources/security/cross-tenant-allowlist.yml` (`platform-only`, `global`, `filtered`, `unseeded`, `skip`). Запись называет один точный ключ маршрута (`METHOD /path`), конечную точку WebSocket, тип сообщения или инструмент MCP; шаблоны со звёздочкой отклоняются, поэтому новый маршрут под указанным путём всё равно проверяется. Сборка падает на маршруте, который не покрыт и не указан, на записи, которая ничему не соответствует, и на целевом чтении с ответом `2xx` на маршруте, до которого доходит контрольный прогон администратора платформы, если маршрут не указан как `filtered` или `global`. Маршрут без указанного HTTP-метода проверяется как `GET`, `POST`, `PUT`, `PATCH` и `DELETE`. Для WebSocket отказом считается только рукопожатие, отклонённое с `401` / `403`, и каждая конечная точка должна отклонять рукопожатие учётной записи без арендатора. `CrossTenantIsolationRegressionTest` содержит сценарные тесты для записей арендатора выше, импорта пакета и согласования шелвинга аварий.

```bash
./gradlew :packages:ispf-server:test --tests 'com.ispf.server.tenant.matrix.*'
```

Результаты по каждой пробе: `packages/ispf-server/build/reports/cross-tenant-matrix/report.md`.

## Локальная platform DB запрещена для тенантов

Любой пользователь с ненулевым `tenant_id` (включая **tenant-admin**) **не может** использовать локальную/platform БД. Разрешены только **внешние** JDBC data sources (удалённые БД). Global `admin` без изменений.

| Правило | Для tenant-вызывающих |
|---------|------------------------|
| `connectionMode=internal` | Запрещено (create / update / test / execute) |
| External JDBC URL | Отклонять localhost, `127.0.0.0/8`, `::1`, link-local, private-диапазоны (`10/8`, `172.16/12`, `192.168/16`, IPv6 ULA) и хост из `spring.datasource.url`. Allowlist драйверов без изменений. Private-диапазоны можно разрешить через `ispf.tenant.datasources.allow-private-addresses=true` (`ISPF_TENANT_DS_ALLOW_PRIVATE_ADDRESSES`) для OT/LAN-деплоев. |
| Script / BFF SQL с пустым `dataSourcePath` | Запрещено (fallback на platform catalog) |
| Migrations / SQL bindings / reports | `dataSourcePath` — только разрешённый external DS |
| Приложения (`/api/v1/applications/**`, инструменты агента для приложений, установка решения из каталога) | Запрещено (`403`): приложения принадлежат платформе |
| Очистка журнала событий | Только `root.tenant.{id}`; пустой путь или предок вроде `root` означает всё поддерево арендатора |
| Чертежи (шаблоны) | Видны, используются для создания объектов и наследования чертежи платформы и те, что учётная запись платформы ограничила этим арендатором (`ownerTenantId`); создавать, изменять и удалять нельзя (`403`) |

SQL зарегистрированного приложения, развёрнутого учётной записью платформы, на PostgreSQL и H2 выполняется под отдельной учётной записью базы данных, которой принадлежит только схема приложения (`ispf.applications.sql-isolation.mode`: `auto`, `required`, `off`). На PostgreSQL пользователю платформы нужна привилегия `CREATEROLE`, а `pg_hba.conf` должен пропускать учётные записи `ispf_app_*`; подробности — в [release-upgrade](release-upgrade.md#3-обновление-платформы-учётные-записи-базы-данных-для-sql-приложений-postgresql).

Внешние DS тенанта: sole-tenant путь `root.platform.data-sources` (storage: `root.tenant.{id}.platform.data-sources`). Guard: `TenantLocalDataAccessGuard`.

## Квоты (BL-126)

| Квота | Где |
|-------|-----|
| `maxObjects` | под `root.tenant.{id}.platform.*` |
| `maxDevices` | `DEVICE` в том же subtree |

Превышение → `409` на `POST /api/v1/objects`.

## Режим изоляции (BL-155)

| Свойство | По умолчанию | Описание |
|----------|--------------|----------|
| `ispf.tenant.isolation-mode` | `logical` | path+API; `hard` — ещё schema provision/drop |
| `ispf.tenant.schema-prefix` | `tenant_` | префикс схемы |
| `ispf.tenant.oidc-tenant-claim` | `tenant_id` | JWT claim (OIDC) |
| `ispf.tenant.db-row-isolation` | `true` | PostgreSQL RLS (`app.tenant_id` / `app.tenant_bypass`) на shared object-таблицах. На H2 — no-op. |

Env: `ISPF_TENANT_ISOLATION_MODE`, `ISPF_TENANT_SCHEMA_PREFIX`, `ISPF_TENANT_OIDC_CLAIM`, `ISPF_TENANT_DB_ROW_ISOLATION`.

### Изоляция строк БД (PostgreSQL RLS)

При `ispf.tenant.db-row-isolation=true` (по умолчанию) на PostgreSQL:

- Миграция `V86__tenant_row_level_security.sql` включает **FORCE ROW LEVEL SECURITY** на path-таблицах (`object_nodes`, `object_variables`, `object_acl_entries`, `event_history`, `variable_samples`, `object_config_audit`, `object_edit_leases`, `alarm_shelves`, `alarm_shelf_requests`).
- На запрос: global admin / без auth → `app.tenant_bypass=on`; пользователь тенанта → `bypass=off` + `app.tenant_id=<id>`.
- Незаданные GUC = default-allow (Flyway / bootstrap / ObjectTreeLoad).
- H2 **не** применяет RLS (Flyway пропускает V86 на H2).

### Честный статус

| Слой | Статус |
|------|--------|
| Логический SaaS A≠B (path + API + role scope + tenant-admin) | **Готово** |
| Sole-tenant / white-label virtual root (`root.platform.*`) | **Готово** (`TenantVirtualRoot`) |
| OIDC claim `tenant_id` | **Готово** |
| Hard schema provision/drop | **Готово** (hooks) |
| DB row A≠B на shared platform-таблицах | **RLS готово** при `ispf.tenant.db-row-isolation=true` (PostgreSQL); физический schema split по-прежнему опционален |

См. также [federation](federation.md), [roadmap](roadmap.md), [security](security.md).
