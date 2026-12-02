# ADR-0066: Модель безопасности платформы (auth, RBAC, tenancy, ACL, secrets)

## Статус

**Accepted** (2026-10-12) — закрепляет уже shipped security-контракт; runtime не меняет.

**Дополнено** (2026-12-02) — слой tenancy и правила 7–10 отражают изоляцию дерева в ядре (#982), платформенные API приложений, каталог чертежей и отдельные SQL-учётки приложений (#983), а также автоматическую матрицу изоляции арендаторов и проверяемые ею записи арендатора (расписания, наборы изменений, операторские приложения).

Канон: [../../en/decisions/0066-security-model.md](../../en/decisions/0066-security-model.md).

## Контекст

Поведение размазано по [security](../security.md), [multi-tenant](../multi-tenant.md), federation on-behalf-of и ADR [0056](0056-webauthn-idp-mfa.md) / [0065](0065-secrets-key-rotation.md). Нужна **одна** запись решения: что ISPF заявляет сегодня, что optional, что Parked.

## Решение

### 1. Слои (снаружи → внутрь)

| Слой | Контракт |
|------|----------|
| **Authentication** | Local Bearer или OIDC JWT; `X-ISPF-Role` **выключен** по умолчанию |
| **HTTP RBAC** | `admin` / `developer` / `operator` / `tenant-admin` (+ custom); матрица `IspfAuthorizationRules` |
| **Tenancy** | Канонические пути `root.tenant.{id}.platform.*`, для арендатора — виртуальный корень `root.platform.*`; проверка в дереве объектов при разрешении пути — для HTTP, WebSocket, агента/MCP и фоновой работы; global `admin` всегда `tenant_id` NULL |
| **Object ACL** | `object_acl_entries` |
| **Member ACL** | Interactive → `MEMBER` (`readRoles` / `writeRoles` / `invokeRoles`); фон → `SYSTEM` |
| **Federation ceiling** | Channel Bearer ∩ `X-ISPF-On-Behalf-Of-*`; заголовки не эскалируют права |
| **Secrets** | Vault/federation ciphertext ([0065](0065-secrets-key-rotation.md)); не в object-tree variables |

### 2. Жёсткие правила

1. `admin` + non-null `tenant_id` **запрещён**.
2. `tenant-admin` не создаёт tenants, не видит чужие ветки, не выдаёт `admin`, не ходит в platform/local JDBC.
3. Interactive user/agent пути — MEMBER; schedulers/bindings — SYSTEM.
4. On-behalf-of = пересечение с ролями канала.
5. Secrets-key / ротация — [0065](0065-secrets-key-rotation.md); plaintext/master key не в дереве.
6. Prod: `local-role-header-enabled=false`; MFA опционален до включения.
7. Арендатору доступны только `root` и `root.tenant.{свой}.platform.*`. Чужие канонические пути, глобальное поддерево платформы, узлы `root.tenant`, некорректные пути и поиск чужого объекта по id → `403` / `404` без данных цели. Фоновая работа над объектом арендатора идёт в контексте этого арендатора. Рукопожатие WebSocket определяет арендатора как HTTP, включая claim OIDC.
8. Учётная запись, которая не global `admin` и не назначена арендатору, получает `403`, как только существует хоть один арендатор (кроме `/api/v1/auth/**`, `/api/v1/info`, `/actuator/**`); недоступный каталог арендаторов → `503`. Контекст арендатора — fail closed.
9. Приложения и каталог чертежей — уровня платформы: арендатору `403` на `/api/v1/applications/**`, инструменты агента для приложений, импорт пакета, установку решения и создание/изменение/удаление чертежей. Чертёж с `ownerTenantId` не виден другим арендаторам. SQL приложения выполняется под учёткой `ispf_app_<schema>`, которой принадлежит только её схема (`ispf.applications.sql-isolation.mode`).
10. Каждый REST-маршрут, конечная точка и тип сообщения WebSocket и инструмент MCP проверяется матрицей изоляции или указан с причиной в `security/cross-tenant-allowlist.yml` (`CrossTenantMatrixTest`); записи называют точные ключи (без шаблонов), и новая поверхность без того и другого ломает сборку. Заявления «Done» ниже действуют для проверяемых поверхностей; каждая запись списка исключений их ограничивает и указывает, почему поверхность не проверяется как данные арендатора.

### 3. Честность tenancy

Logical SaaS + virtual root + OIDC claim + PG RLS — **Done**. Изоляция дерева на границе разрешения путей (#982), отказ учёткам без арендатора, платформенные приложения и каталог чертежей (#983), SQL-учётка приложения (PostgreSQL и H2; `auto` переходит на соединение платформы только пока нет арендаторов), матрица изоляции в backend CI — **Done**; заявления действуют для проверяемых матрицей поверхностей и ограничены записями списка исключений (точные ключи с причинами). Устаревшие расписания и наборы изменений хранят арендатора-владельца и видны и применяются только в нём; импорт пакета — только для учётных записей платформы. Hard schema hooks — **Done**, но shared tables + RLS. Physical table routing всех platform tables — **не заявлено**. H2 RLS — **no-op**.

### 4. Вне скоупа

WebAuthn / IdP OTP — [0056](0056-webauthn-idp-mfa.md) (**Parked**, BL-194). Pen-test G-01 — evidence, не смена модели.

## Последствия

Runbooks остаются how-to; этот ADR — **граница продуктовых заявлений** для тендеров и scorecard. Новые security-фичи правят этот ADR или дочерний со ссылкой сюда.

## Связанное

- [security](../security.md), [multi-tenant](../multi-tenant.md), [0065](0065-secrets-key-rotation.md), [0056](0056-webauthn-idp-mfa.md)
