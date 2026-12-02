> **Язык:** русская версия. Английский оригинал: [../../CHANGELOG.md](../../CHANGELOG.md).

# Журнал изменений (ISPF)

Краткое русское зеркало. Полные формулировки и ссылки — в корневом `CHANGELOG.md`.

**Область:** ядро платформы, server, web-console, драйверы, AI agent.  
Changelog отдельных application bundles — в манифестах пакетов.

## [Unreleased]

### Добавлено

- **modbus-tcp SCADA write/poll** — типизированная запись HOLDING (FLOAT/INT/DOUBLE + byte order), `holdingWriteFc` 6/16 (по умолчанию 16), пакетное чтение с `pollMaxGap` (по умолчанию `0`), опциональные неположительные `*FrameOffset`, частичный успех poll и holdoff после write.

### Изменено

- **Ломающее изменение: изоляция деревьев арендаторов закрыта по умолчанию, глобальные автоматизации больше не видят `root.tenant.*`.**
  - Глобальные правила тревог, корреляторы, процессы, расписания и правила привязок (объекты под `root.platform.*`) теперь работают в глобальной области и не могут ни читать, ни указывать объекты под `root.tenant.*`: такие ссылки считаются несуществующими. Перед обновлением найдите глобальные автоматизации, которые указывают в раздел арендатора, и перенесите каждую в его собственное дерево `root.tenant.<id>.platform.*` (или создайте заново под учётной записью этого арендатора).
  - Как только в системе появился хотя бы один арендатор, пользователь, который не является глобальным `admin` и не привязан к арендатору, получает HTTP 403 на любой вызов API, кроме `/api/v1/auth/*`, `/api/v1/info` и `/actuator/*` (подключение по WebSocket тоже отклоняется). Это касается и встроенных глобальных учётных записей `operator` и `developer`, и любого другого глобального пользователя без роли `admin`: они теряют доступ к API, как только создан первый арендатор. Привяжите таких пользователей к арендатору или выдайте им роль `admin`. Пока арендаторов нет (установка для одного заказчика), поведение прежнее. Оставить ли глобальным ролям без `admin` просмотр только для чтения или только глобальной части дерева — открытое решение владельца продукта; в этом выпуске сохраняется закрытое поведение. Если таблицу арендаторов не удаётся прочитать, такие запросы получают HTTP 503 вместо 403.
  - Каталог шаблонов (blueprints) общий для всех: пользователи арендатора получают HTTP 403 на `POST /api/v1/blueprints`, `PUT` / `DELETE /api/v1/blueprints/{id}` и `POST /api/v1/blueprints/from-object`, а установка решения арендатором сообщает об ошибке для каждого шаблона в пакете вместо записи его в общий каталог. Отклонённый запрос ничего не меняет. `GET /api/v1/blueprints/attachments` и `upgrade-instances` охватывают только объекты, видимые вызывающему.
  - `GET` / `PUT /api/v1/credentials/by-path` разрешают путь в разделе вызывающего арендатора (`root.platform.credentials.x` арендатора — это его собственный `root.tenant.<id>.platform.credentials.x`), отклоняют пути вне его области с HTTP 403 и требуют права чтения / записи на путь.
  - Значение `webhookSlug` у процесса глобально (в адресе вебхука нет арендатора), поэтому теперь оно должно быть уникальным среди всех арендаторов: активация процесса с занятым значением отклоняется с HTTP 400 `webhookSlug is already in use`, а уже неоднозначное значение (несколько активных процессов) отключает вебхук, а не отдаёт его последнему из них. Переименуйте один из дубликатов и активируйте процесс заново. Та же проверка действует при изменении `webhookSlug` или `status` процесса через общий API переменных (`PUT /api/v1/objects/by-path/variables`); проверка и активация выполняются атомарно. Уникальность соблюдается и между узлами кластера: при активации процесс берёт в базе короткую аренду на это значение (`platform_leader_locks`), поэтому другой узел, до которого активация ещё не дошла, не сможет занять то же значение; если не удаётся прочитать таблицу аренд или дерево процессов, активация отклоняется с HTTP 503 (деактивация при этом выполняется). Аренда снимается, если активация не удалась или если узел, который её держит, деактивирует процесс или меняет его значение; значение, освобождённое на другом узле, можно занять примерно через две минуты. Процесс, который уже активен с этим значением (повторная активация, повторная установка пакета, повтор запроса на другом узле), аренду не берёт и не блокируется.
  - `GET /api/v1/workflows/instances/{id}/steps`, `POST /api/v1/workflows/instances/{id}/cancel` и `POST /api/v1/workflows/dead-letters/{id}/resolve` для чужого экземпляра или чужой записи недоставленных сообщений отвечают обычным «не найдено» (без пути процесса в теле; ничего не отменяется и не помечается разрешённым).
  - Проверка уникальности `webhookSlug` охватывает всех, кто меняет `webhookSlug` или `status` процесса, а не только REST API: инструменты агента, ссылки платформы (`write()`), запись переменных из скриптов, правила привязок и пакеты решений. Правило привязки, которое скопировало бы значение, занятое другим активным процессом, не применяется и записывается как неудачное вычисление.
  - Ссылка на отсутствующий или невидимый объект из коррелятора, отложенного оповещения (alarm shelf) или правила привязки теперь даёт HTTP 404 (у корреляторов был 400) — тот же код, что уже был у правил тревог. Исключение на уровне сервиса осталось `IllegalArgumentException` с текстом `Unknown object: <путь>`.

- **modbus-tcp write** — при наличии обоих полей предпочтение `value`, затем `raw`; `INT16`/`UINT16` через `Math.rint` (`250.7` → `251`). `RAW` с `count > 1` на запись отклоняется.

### Исправлено

- Изоляция дерева объектов по арендаторам в ядре: строгая граница видимости перенесена в `ObjectTreeTenantContext` и `ObjectTree` (`register`, `updateNodeType`, `resolveVisiblePath`, `requireVisiblePath`, `findByPath`, `findById`, `ensureParentLink`, `childrenOf`, `findByPathPrefix`, `findByTypes`, `findCandidates`, `all`, `resolveChildPath`, `delete`), поддержана в HTTP-фильтре `TenantTreeScopeFilter`, `ObjectWebSocketHandler` и фоновых/асинхронных движках с привязкой к пути владельца (`AlertRuleService`, `BindingRuleEngine`, `EventCorrelatorService`, `EventFilterObjectService`, `ProcessProgramRunner`, `PlatformSchedulerService`, `PlatformJobWorkerScheduler`, `WorkflowService`, `WorkflowInstanceControl`, `WorkflowCronTriggerService`, `WorkflowEventTriggerIndex`, `WorkflowRetryScheduler`, `WorkflowWebhookIndex`, `MqttGatewayIngressDispatchService`, `AnalyticsEngineService`, `AnalyticsTagCatalogService`, `EventFrameVariableChangeListener`, `AlarmShelfService`, `AlarmShelfApprovalService`, `ObjectPathPattern`). Для арендатора видимы только `root` и ветка `root.tenant.<id>.platform.*` с прозрачной трансляцией виртуального корня `root.platform.*`; пути других арендаторов, глобальные пути, промежуточные узлы (`root.tenant`, `root.tenant.<id>`), некорректные пути (пустые сегменты вроде `..` или точки в конце, управляющие символы, сегмент идентификатора арендатора с пробелом или косой чертой) и поиск по чужому идентификатору (`findById`) не разрешаются (`ObjectNotFoundException` / HTTP 404). Глобальный `admin` без привязки к арендатору сохраняет полный обзор дерева, а фоновая обработка объектов арендатора больше не может обращаться к чужим разделам. По итогам ревью: область больше не приводит идентификатор арендатора к нижнему регистру (пути с заглавными буквами работают для фоновых правил); `AnalyticsTagCatalogService.countHistoryEnabledVariables` экранирует `_` и `%` в `LIKE`; `ObjectManager.syncPathFromDatabase` / `reloadPathFromDatabase` / `syncVariableFromDatabase` приводят путь к каноническому виду в области вызывающего и игнорируют невидимые пути до синхронизации без области; активная область передаётся в асинхронную обработку Spring MVC (`Callable`, асинхронная диспетчеризация), `@Async`, пул аналитических запросов, запуски агента и опрос прогресса по SSE, а рабочие потоки пула всегда получают обратно свою прежнюю область. По итогам независимого ревью: события глобальных объектов больше не доходят до пользователей арендатора через `GET /api/v1/events`, фильтры событий, доставку по WebSocket и федерацию (проверка прав больше не считает сохранённый глобальный путь `root.platform.*` собственным путём арендатора); `POST /api/v1/blueprints` от арендатора с именем глобального шаблона больше не удаляет глобальное определение; имена объектов с пробелами, `/` и `\` снова допускаются, а строка `object_nodes` с некорректным путём пропускается с записью в журнал ошибок, а не останавливает загрузку дерева; `DELETE /api/v1/objects/by-path` для пути пользователя или роли выполняет те же проверки арендатора и администратора, что и API пользователей и ролей (администратор арендатора больше не может удалить пользователей другого арендатора); подключение по WebSocket определяет арендатора так же, как HTTP-запросы, в том числе по атрибуту арендатора в токене OIDC (`ispf.tenant.oidc-tenant-claim`).
- Dependabot npm в web-console: override `cross-spawn` **7.1.0** (#154) и `glob` ^13/^14 / workbox **14.0.7** (#153). Алерт Guava #135 закрыт: runtime уже на `33.8.0-jre`.
- Запись переменной окна коррелятора: `PUT /api/v1/objects/by-path/variables` для `windowSeconds` у `CORRELATOR` теперь применяет правило окна из сохранения. Отрицательное значение и значение вне диапазона `int` отклоняются с HTTP 400 (`windowSeconds must be >= 0` / `windowSeconds must be <= 2147483647`); `0` дополнительно отклоняется для шаблонов `SEQUENCE` и `WINDOW` (`windowSeconds must be > 0 for <PATTERN> pattern`), где нулевое окно схлопывается. При отклонении сохранённое значение не меняется; для остальных шаблонов `0` по-прежнему допустим. Проверка работает только в REST-контроллере, другие пути записи не затронуты. Остальные переменные коррелятора этим изменением не проверяются.
- Запись переменной сообщения тревоги: `PUT /api/v1/objects/by-path/variables` для `triggerMessage` у `ALERT` теперь компилирует выражение той же проверкой, что и создание/обновление правила. Нечитаемое сообщение отклоняется с HTTP 400 `triggerMessage: Invalid expression: …`, сохранённое значение не меняется; пустое сообщение по-прежнему допустимо. Закрыт только путь записи переменной: уже сохранённое нечитаемое сообщение не исправляется, и при срабатывании правило по-прежнему не сможет его вычислить — такие сообщения нужно поправить или очистить вручную.
- Запись переменной цели правила тревоги: `PUT /api/v1/objects/by-path/variables` для `targetObjectPath` у `ALERT` теперь требует существующий объект — той же проверкой `ObjectManager.require`, что и создание/обновление правила. Отсутствующий путь отклоняется с HTTP 404 `Object not found: …`, сохранённое значение не меняется; проверяется и хранится исходное значение без `trim` (путь с пробелами по краям не находится), а не строка или `null` отклоняются с HTTP 400 `targetObjectPath must be a string`. Закрыт только путь записи переменной: уже сохранённые правила с несуществующей целью этим изменением не исправляются.
- Запись переменных таймингов правила тревоги: `PUT /api/v1/objects/by-path/variables` для `delaySeconds`, `pollIntervalMs` и `deactivateDelaySeconds` у `ALERT` теперь отклоняет отрицательное число (или числовую строку) с HTTP 400, сохранённое значение не меняется — то же правило, что create/update правила применяют при сохранении. Ноль по-прежнему допустим. Проверка выполняется в том же шаге правила тревоги, что и проверка `conditionExpr` / `deactivateExpr` (`ObjectVariableService.validateExternalAlertVariable`). Остальные переменные тревоги этим изменением не проверяются.
- Запись переменной `watchVariable` правила тревоги: `PUT /api/v1/objects/by-path/variables` для `watchVariable` у `ALERT` теперь делает ту же проверку, что создание/обновление правила: такая переменная должна быть у объекта-цели правила. Пустое значение или `null` отклоняются с HTTP 400 `watchVariable is required`, не строка — с `watchVariable must be a string`, неизвестное имя — с `Unknown watchVariable: …`; при отклонении сохранённое значение не меняется. Закрыт только путь записи переменной: уже сохранённые правила с несуществующей наблюдаемой переменной этим изменением не исправляются.
- Запись переменной `rateLimitSeconds` правила тревоги: `PUT /api/v1/objects/by-path/variables` для `rateLimitSeconds` у `ALERT` теперь действует по тому же правилу, что создание/обновление правила: отрицательное целое отклоняется с HTTP 400 `rateLimitSeconds must not be negative`, а значение, которое не целое число (текст, дробь или число вне диапазона `int`), — с `rateLimitSeconds must be an integer`; `0` по-прежнему допустим. При отклонении сохранённое значение не меняется. Закрыт только путь записи переменной: уже сохранённые правила с отрицательным пределом частоты этим изменением не исправляются.
- Запись переменной `anomalyModelId` правила тревоги: `PUT /api/v1/objects/by-path/variables` для `anomalyModelId` у `ALERT` теперь делает те же проверки, что создание/обновление правила. Идентификатор модели, которая не загружена, отклоняется с HTTP 400 `Unknown anomalyModelId: …`, не строка — с `anomalyModelId must be a string`; очистка идентификатора отклоняется с `conditionExpr is required when anomalyModelId is empty`, если у правила нет сохранённого `conditionExpr` — безопасного логического выражения. При отклонении сохранённое значение не меняется. Закрыт только путь записи переменной: уже сохранённые правила с незагруженной моделью этим изменением не исправляются.
- Запись переменных правила тревоги: `PUT /api/v1/objects/by-path/variables` для `conditionExpr` и `deactivateExpr` у `ALERT` теперь проходит ту же проверку условия, что и создание правила (булево CEL-выражение и проверка безопасности formal verification). Нечитаемое выражение отклоняется с HTTP 400, сохранённое значение не меняется; пустой `conditionExpr` отклоняется, если у правила нет `anomalyModelId`, пустой `deactivateExpr` по-прежнему допустим. Внутренние записи из `AutomationTreeService` (создание/обновление правил и восстановление из legacy-таблиц, включая правила по модели аномалий) эту проверку не проходят и не затронуты.
- Запись переменной фильтра payload коррелятора: `PUT /api/v1/objects/by-path/variables` для `payloadFilterExpr` у `CORRELATOR` теперь компилирует выражение той же проверкой, что и создание/обновление коррелятора. Нечитаемое выражение отклоняется с HTTP 400 (`payloadFilterExpr: Invalid expression: …`), сохранённое значение не меняется; пустое выражение и `false` по-прежнему допустимы. Проверка работает только в REST-контроллере (`EventCorrelatorService.validateExternalPayloadFilter`), рядом с проверкой `windowSeconds`. Остальные переменные коррелятора этим изменением не проверяются.
- Запись переменных фильтра событий: `PUT /api/v1/objects/by-path/variables` для `filterExpression` у `EVENT_FILTER` теперь компилирует выражение той же проверкой, что и создание/обновление фильтра. Нечитаемое выражение отклоняется с HTTP 400, сохранённое значение не меняется; пустое выражение по-прежнему допустимо (фильтр пропускает все события). Остальные переменные фильтра, включая `minSeverity` и `maxSeverity`, этим изменением не проверяются.
- Запись переменной окна фильтра событий: `PUT /api/v1/objects/by-path/variables` для `timeWindowMs` у `EVENT_FILTER` теперь применяет те же границы, что создание/обновление фильтра. Отрицательное значение и значение выше `Integer.MAX_VALUE` (2147483647) отклоняются с HTTP 400 (`timeWindowMs must not be negative` / `timeWindowMs must not exceed 2147483647`), сохранённое окно не меняется; `0` по-прежнему допустим. Обе проверки (`filterExpression` и `timeWindowMs`) выполняются в `EventFilterObjectService.validateExternalVariable`.
- Шаблон Driver DDK: `ispfVersion` в `packages/ispf-driver-ddk/template/gradle.properties` поднят до `1.0.19`, как `version` платформы; после выпуска 1.0.19 там оставался `1.0.0`, и `DriverDdkTemplateTest` падал в задаче `driver-packs`.
- Запись переменных отчёта: `maxRows` отклоняет неположительные числа и числовые строки; `refreshIntervalMs` у dashboard/mimic/report — то же для строк и значений выше `Integer.MAX_VALUE`.
- Валидация определения отчёта: save/deploy отклоняют пустой title, пустой `field` колонки, пустое имя параметра (имена обрезаются), нескалярные `defaultParameters` и `dataSourcePath` без существующего `DATA_SOURCE` (сначала tenant allow, затем lookup по каноническому пути; run/list — только allow). SQL отчёта отклоняет `;` вне кавычек/комментариев; завершающая `;` снимается при validate/store/run.
- Binding `call`/`fire`/`queryRows`/`queryScalar`: possessive-захваты аргументов против polynomial ReDoS; `call(fn, )` и `queryRows( )` по-прежнему матчятся.
- Режим refresh у SQL-binding: create/update отклоняют `refresh`, кроме `manual`, `on_schedule`, `on_event`, `on_function_success` (с учётом регистра) и старого псевдонима `interval`, — HTTP 400; пустое значение по-прежнему `on_schedule`. Совместимость: развёртывание пакета/дерева с неизвестным или в другом регистре `refresh` (например `MANUAL`) теперь завершается 400 вместо тихой замены на `on_schedule`. Уже сохранённое неверное значение читается как `on_schedule`.
- Контекст-binding: `target.path` — минимум два сегмента под `selection`/`params`/`widgets` в `@dashboardContext`, путь обрезается при сохранении; `root.…` и одиночный корень отклоняются на live save. Синхронизация/отвязка шаблонов (`saveRulesAllowingUnresolvedPlaceholders`) сохраняет старые чужие корни и `${…}` из шаблона, чтобы соседние правила не падали; перед следующим live save чужой корень нужно поправить или удалить.
- Источник данных SQL-binding: create/update требуют, чтобы `dataSourcePath` указывал на существующий `DATA_SOURCE` (путь обрезается и хранится обрезанным; пустой — HTTP 400, затем tenant allow, затем поиск: отсутствующий путь — HTTP 400 `Unknown data source`, объект другого типа — `Not a data source object`). Совместимость: уже сохранённый binding с пустым `dataSourcePath` нельзя обновить, даже чтобы отключить, пока не задан источник.
- SQL в скрипте: непустой `dataSourcePath` должен указывать на существующий `DATA_SOURCE` (путь обрезается); пустой путь по-прежнему допустим (каталог платформы).
- Источник данных миграции: create/update миграции (`POST /api/v1/migrations`) требуют, чтобы `dataSourcePath` указывал на существующий `DATA_SOURCE` (путь обрезается и хранится обрезанным; пустой отклоняется, затем tenant-проверка lookup, затем поиск объекта). Установка bundle выполняет ту же проверку до SQL миграций; отказ (нет источника, неверный тип или 403 tenant-guard) даёт `PARTIAL` с причиной в `errors`, а не обрыв после register. Совместимость: уже сохранённую миграцию с пустым `dataSourcePath` нельзя обновить, пока не задан источник.
- Шаги скрипта до сохранения: ghost-переменные, пустой SQL/`setVar`, битый литеральный spec у queryRows/scan_objects (шаблоны `${…}`/`$name` пропускаются); lookup через `ObjectManager.require`; `ObjectQuerySpecParser` — Spring-бин; имена функций/workflow при save не требуются; `;` в литералах/комментариях SQL на save не режется.
- Корреляторы: create/update принимают событие, объявленное на узле `ALERT` (как в рантайме через `targetObjectPath`); при update проверка источника только если обрезанные `objectPath` / `eventName` / `secondEventName` реально меняются — консоль может выключить коррелятор, снова отправив тот же `eventName`.
- Тип источника функции: пустая/`"  "` строка в `canonicalSourceType` снова считается отсутствием типа (`null`), как до #930; `" script "` по-прежнему нормализуется в `script`.

## [1.0.19] - 2026-11-29

### Добавлено

- ИИ-помощник на hosted ui-pack: каждая страница `/apps/<appId>/` получает круг справа внизу (`/ispf-embed/operator-agent-fab.js`). Он ходит с Bearer вошедшего пользователя и со scope, инструкциями и документами этого операторского приложения. На экранах входа и регистрации круга нет. Круг можно перетащить, место запоминается в браузере. Круги консоли платформы (Admin Copilot и операторская оболочка) двигаются так же и помнят то же место. Язык панели по умолчанию русский, переключатель RU/EN запоминается в браузере (`data-lang="en"` оставляет английский). К вопросу прикладывается видимая таблица открытой страницы. Pack-scoped токен может вызывать `/api/v1/operator-apps/{appId}/agent/**` только для своего `uiPackAppId`. Аварийное выключение: `ISPF_UI_PACK_INJECT_OPERATOR_AGENT=false`. При раздельном nginx нужен прокси `/ispf-embed/`.
- Эталонный виртуальный кластер: `POST /api/v1/platform/presets/virt-cluster` ставит встроенный проект (три устройства `virtual`, хаб, дашборды обзора и детализации, тревога `virt-cluster-error`, операторское приложение `platform`). Документация: [virt-cluster.md](virt-cluster.md). Занятый порт 8080 узнаётся по `GET /api/v1/info` и `GET /api/v1/auth/config`. Эти вызовы не называют каталог клона. Профили Spring — `profile.activeProfiles` в `GET /api/v1/platform/effective-config`, если профиль активен.
- Запуск из клона: `AGENTS.md` и вариант В быстрого старта дают команду профиля `local` для PowerShell и bash. API готово, когда `/api/v1/info` содержит `version`, а `/actuator/health` — `UP`. `bootRun` из исходников отдаёт только API на порту 8080; консоль на порту 5173 запускает `npm run dev` в `apps/web-console`. Обёртка Gradle стартует на JDK 17–27, сервер работает на JDK 25 (плагин Foojay скачивает его, если JDK 25 ещё не установлен). Нужен Python 3 в `PATH`. `docs/http/local-session.ps1` проверяет драйвер `virtual` и запускает `demo-sensor-01`. Дальше демо-решения — бесплатные карточки в Система, вкладка Решения (`https://marketplace.ispf.ai`): `POST /api/v1/solutions/marketplaces/default-publisher/listings/{slug}/install`. `operator` получает 403.

### Изменено

- `triggerMessage` у alert-правил: при create/update непустое значение компилируется как CEL до записи (HTTP 400 `Invalid expression: …`). Обычный текст без кавычек больше не сохраняется — нужен литерал вроде `'Temperature exceeded 80 C'`. Пустое/`null` по-прежнему допустимы. Уже сохранённый plain text остаётся до следующей записи поля (консоль при сохранении шлёт текущее значение). Пример и ADR-0039 обновлены.
- Целочисленные поля JSON-запросов: `spring.jackson.deserialization.accept-float-as-int=false`. Дробный токен для `Integer`/`int` (`ttlMinutes`, `delaySeconds`, …) даёт HTTP 400 `Invalid JSON request body` вместо молчаливого обрезания. Целочисленный токен вроде `2` по-прежнему принимается. Токены с точкой или экспонентой (`2.0`, `1e2`) тоже отклоняются, даже если значение целое. Затронут Spring HTTP-маппер; места с `new ObjectMapper()` без отключения фичи по-прежнему обрезают.

### Исправлено

- Корреляторы: create/update отклоняют `eventName` / `secondEventName`, которых нет у объекта; пути и имена обрезаются при сохранении; при update проверка только при смене path/событий (можно выключить коррелятор с пропавшим событием). Неизвестный object path отклоняется для всех типов действий.
- MariaDB Connector/J: пин `mariadb-java-client` **3.5.11** (Dependabot #148–#151).
- CSP hosted ui-pack: в `script-src` добавлен `'wasm-unsafe-eval'` (Freedoom / DOOM WASM); полного `'unsafe-eval'` нет. ADR-0073 и nginx `/apps/`.
- Правила binding с целью `event`: при истинном условии событие публиковалось на каждом проходе цепочки, пока лимит в 8 проходов не останавливал её с ошибкой, и так же на каждой следующей активации. Правило с непустым `condition` теперь публикует событие один раз, когда условие становится истинным, и снова — только после активации, на которой условие ложно. Каскады от собственных записей объекта, новые значения телеметрии, сохранение правил и перезапуск не публикуют его повторно; состояние хранится в `@bindingState`. Событие `onEvent` / `onEventRef` или тик `periodicMs` публикует событие каждый раз, когда условие выполняется, а правило с пустым условием — один раз на активацию.

## [1.0.0] - 2026-11-16

Первый стабильный тег платформы. В релиз входит `main` после `v0.9.208`. С 1.0.0 minor и patch сохраняют обратную совместимость документированного HTTP `/api/v1` и driver SPI ([ADR-0064](decisions/0064-release-compatibility-lts.md)).

### Добавлено

- Шаблон драйвера вне этого репозитория: `./gradlew publishDdkApi` публикует `com.ispf:ispf-core` и `com.ispf:ispf-driver-api` в локальный Maven с `version` из `gradle.properties`. `packages/ispf-driver-ddk/template/` — сборка Gradle на этих координатах (`ispfVersion` совпадает с опубликованной). `gradle assembleDriverPack` пишет `build/driver-pack/ispf-driver-acme-widget/`. Драйвер, который остаётся в дереве, по-прежнему модуль `packages/ispf-driver-*` и строка в `gradle/driver-packs.json`. Документация: [driver-ddk.md](driver-ddk.md).
- Первый день с CLI: `ispf login` сохраняет токен локального профиля в `~/.ispf/credentials.json` и не печатает его. `ISPF_API_TOKEN` важнее файла; сохранённый токен не используется, если `ISPF_BASE_URL` другой. `ispf doctor` проверяет `/api/v1/info`, `/actuator/health`, токен и регистрацию драйвера `virtual`. `ispf --version` печатает версию CLI. `validate`, `diff` и `deploy` берут сохранённый токен. Шаблон CI проверяет бандл через `ispf validate --local --strict`, а при заданном адресе сервера — ещё и `--app --strict`. Документация: [tools/ispf-cli/README.md](../../tools/ispf-cli/README.md).
- Сбои первой сессии: [troubleshooting.md](troubleshooting.md) (канон — [en/troubleshooting.md](../en/troubleshooting.md)). Закрытый порт, неверный профиль Spring, отказ `admin` / `admin`, отсутствующий драйвер `virtual`, MQTT на локальном профиле, `LOGIC_HOST_DEVICE` и пустой тренд. Страницы известных ограничений начинаются с того, что есть и чего нет на ноутбуке для оценки. Русская страница теперь содержит те же разделы, что и английская.
- Compose для оценки: `deploy/docker-compose.evaluate.yml` поднимает `ghcr.io/iot-solutions-ru/ispf-server:latest`, Mosquitto и лабораторный фикстур Modbus TCP. Порты привязаны к `127.0.0.1`. Внутри сети compose подчинённый — `modbus:502` (с ноутбука порт `5502`), устройству `mqtt` нужен `brokerUrl` `tcp://mosquitto:1883` (анонимно, без TLS, не для цеховой сети). Holding-регистры 0..2 при старте `0x1111`, `0x2222`, `0x3333`. Корневой `docker-compose.yml` по-прежнему не запускает ISPF.
- Стенд без ПЛК: [lab-without-plc.md](lab-without-plc.md) (канон — [en/lab-without-plc.md](../en/lab-without-plc.md)). `ispf deploy` принимает файл `bundle.json`. Страница выкладывает `lab-training` и `lab-mqtt-temperature`, поднимает Mosquitto из корневого compose и лабораторный фикстур Modbus TCP и даёт вызовы `configure` драйвера. `metadata.broker` в MQTT-бандле — не настройка драйвера.
- Локальные вызовы API: `docs/http/local-session.http`, `local-session.ps1` и коллекция Postman (config, login, info, health, список драйверов, `demo-sensor-01`). Файл `.http` и `local-session.openapi.yaml` также вызывают `/bundle/validate` и deploy. Скрипт (`-BundlePath`) только выкладывает (сервер проверяет перед apply). `/v3/api-docs` и `/swagger-ui.html` по-прежнему 404. `POST /api/v1/drivers/runtime/start` — developer или admin; `operator` получает 403.
- Оценочные драйверы в релизе: portable-архив и образ GHCR содержат набор `syncDevDriverPacks` в каталоге `drivers/` (`virtual`, `modbus`, `mqtt`, `http`, `jdbc` и остальные из этого короткого списка). Скрипты запуска выставляют `ISPF_DRIVER_PACKS_DIR`, если переменная пуста. Удаление `data/` пакеты не стирает. OPC UA, SNMP и остальные 160+ протоколов в архив не входят (`syncAllDriverPacks` или air-gap). Отдельный файл релиза: `driver-packs-dev.tar.gz`.
- TLS у драйвера `websocket`: `useTls` шифрует сокет. Пустое значение или `false` оставляет открытый сокет. `caCertPath` — необязательный PEM-файл, которому доверяют вместе с хранилищем Java. Заданный порт не меняется; у публичных wss-серверов обычно 443.
- Пределы осей графика bubble: в редакторе задаются необязательные минимум и максимум по горизонтали и вертикали. Пустое поле следует за точками. Оба конца оси держат её на месте.
- Копирование функции внутри объекта: на вкладке «Функции» сохраняется вторая функция с новым именем. Копия получает схемы, тело, источник данных, версию и роли вызова. Вызовы по исходному имени остаются у исходной функции. Диалог требует свободное имя.
- Копирование переменной внутри объекта: на вкладке «Переменные» создаётся вторая переменная с новым именем. Копия сохраняет схему, текущее значение, флаги чтения и записи, роли и настройки истории. Точки историка и привязки, которые называют исходное имя, остаются у исходной переменной.
- Импорт одного узла в папку каталога: в списке папки кнопка «Импорт из JSON». Файл — экспорт поддерева ровно с одним узлом; путь в файле не используется, имя задаётся при импорте, объект создаётся в открытой папке. Импорт в каталог mixin, типов экземпляров или singleton регистрирует blueprint и копирует определение, если исходный тип есть на этом сервере. `POST /api/v1/platform/backup/import-node`. Восстановление поддерева на тех же путях без изменений.
- Effective configuration (ADR-0033 волна 1B): `GET /api/v1/platform/effective-config` (роль чтения) — resolved replica profile и снимок `resolvedPools`. В docs demostand предпочтительны именованные профили; потировые env-ручки — устаревший escape hatch.
- CSP и scoped-токен hosted ui-pack (ADR-0073, волна 2A): заголовки CSP/COOP/CORP на `/apps/<appId>/`; claim `uiPackAppId` пускает только BFF и запрещает admin API; логин partner-пака — 403 по Referer / `X-ISPF-Ui-Pack-App` / cookie `ISPF_UI_PACK_CTX`. Остаток: редкий путь без cookie и без сигналов; Cosign / отдельный origin не заявлены.
- ADR 0068–0076 (excellence gaps): backup/DR, consistency кластера, N→N+1, UNS, edge fleet, ui-pack trust, historian quality, OTel/SLO, external secrets — honesty-контракты; код-остатки явные.
- Модель безопасности платформы (ADR-0066): auth → RBAC → tenancy → object/MEMBER ACL → federation ceiling → secrets; жёсткие правила и таблица честности; ссылки из `security.md` / `multi-tenant.md` (без смены runtime).
- Quality сэмпла историка (ADR-0074, волна 2B): nullable `quality` в `variable_samples` (Flyway `V94`); jdbc TCK гоняет `GOOD` / `UNCERTAIN` / `BAD`. Null — неизвестно, не GOOD. Колонка есть в bootstrap ClickHouse; `HistorianQualityClickHouseTckTest` гоняет quality при `ISPF_CLICKHOUSE_QUALITY_TCK=true` (не default CI). Cassandra/Scylla остаётся experimental и quality не хранит. Сбой dual-write в ClickHouse увеличивает `ispf.historian.dual_write.secondary_failures`.
- Lab-гейт upgrade bundle (ADR-0064 волна 2): `BundleUpgradeCompatGateTest` — catalog `marketplace-demo` с `formatVersion: 1`, reject неподдерживаемого формата, redeploy local marketplace; docs [release-upgrade](release-upgrade.md). Честность: только lab, не cluster N→N+1.
- Envelope secrets-key + ротация (ADR-0065): ciphertext `ispf1.<keyId>.…`; legacy Base64 читается; `secrets-previous-key` для dual-read; `POST /api/v1/federation/secrets-key/reencrypt`; смена DATABASE-ключа из UI перешифровывает vault/federation на месте.

### Изменено

- Схему операторской переменной можно менять в диалоге переменной. Строки сохраняют значения полей того же типа; удалённые поля уходят из текущего значения; новые поля пустые. Точки историка не переписываются. Переменные драйвера, каталога и зарезервированные имена остаются фиксированными. Повторное применение blueprint может вернуть схему из каталога.
- Вкладка «Драйвер» больше не затирает правку `driverConfigJson` и `driverPointMappingsJson` на каждом опросе точек. Поля обновляются с сервера, когда меняется сама привязка.
- Точка `@raw` у драйвера WebSocket хранит текст кадра этого опроса. В режиме подписки это выбранное сообщение `publish`.
- Переменные встроенной схемы каталога нельзя удалить с вкладки «Переменные»: дашборд, источник данных, расписание, оповещение, workflow и остальные типы каталога, включая `blueprintType` и `suitabilityExpression` у blueprint. Переменная, которую оператор добавил на том же объекте, по-прежнему удаляется. То же имя на пользовательском объекте или устройстве удаляется.
- Имя функции в «Новом расписании» и в редакторе расписания выбирается из списка функций указанного объекта.
- Имя каталога остаётся папкой только на своём месте: `root.platform.{leaf}`, `root.tenant.{id}.platform.{leaf}` или `applications.{appId}.{leaf}` (`migrations`, `reports`, `schedules`, `bindings`, `functions`, `screens`). Объект с именем `migrations`, в том числе singleton blueprint, сохраняет свой тип и удаляется.
- Импорт в каталог mixin, типов экземпляров или singleton сохраняет цель `CUSTOM` или `DEVICE`. Другой тип исходного узла, например миграция, становится целью `CUSTOM`. Вид blueprint по-прежнему задаёт папка.
- Удаление объекта в каталоге blueprint снимает и определение типа. Повторное создание с тем же именем больше не отвечает 409 `Model already exists`, когда узла уже нет.
- Плейбук показа заказчику: [customer-demo-playbook](customer-demo-playbook.md) (MES / OT+HMI+air-gap, 30–60 мин).
- Air-gap RSA signed gate по умолчанию: compose `require-signed`/`enforce=true`, profile `prod`; evidence [air-gap-signing](../evidence/air-gap-signing/README.md); Cosign по-прежнему Gap. Scorecard air-gap 7.7→7.8.
- Ship-canon на HTTP deploy (ADR-0060): `POST .../deploy?strict=true` валидирует перед apply и отвечает **400** (`shipCanon`) при `LOGIC_HOST_DEVICE`; без `strict` поведение авторства без изменений. CLI: `ispf deploy --strict`.
- Синхронизация claim boundaries: [adr-tension-resolution](adr-tension-resolution.md) — волны 1B/1C/2A/2B Closed (2B Closed Partial); убран устаревший residual «без Referer логин возможен»; scorecard openness / 0054 / 0073 выровнены. Оценки без изменений.
- Honesty-проход ADR «поправить» → сильные контракты: 0003, 0006, 0008, 0013, 0025a, 0031, 0033, 0035, 0039, 0042, 0045, 0054, 0056, 0060 (Done/Partial/Gap, без оверсейла).
- Honesty-проход ADR «статус» → сильные: 0016a/b (алиасы + sales honesty), 0019 (дата + phase 3 Partial), 0025b (experimental tier); 0066/0067 усилены в своих PR.
- Разгрузка ADR «разгрузить» → сильные: 0005, 0017, 0026, 0027, 0046, 0049 — решение в ADR, knobs/бенчи в runbook.
- `formatVersion` bundle + политика релизов (ADR-0064): опциональное целое в манифесте (нет поля ⇒ `1`); validate/deploy отклоняет неподдерживаемые форматы; pull-from-tree пишет `1`. ADR про совместимость/LTS и Flyway expand/contract.
- Гигиена реестра ADR: алиасы дублей (**0016a/b**, **0025a/b**); терминология 0011 → MIXIN/INSTANCE/SINGLETON; 0037 и README Flyway PostgreSQL — `V1` + инкременты `V71+`; статусы 0038/0039 Accepted; волна 4 в 0049 (vault) — partial; 0053 — YARG/docx4j удалены; закрыты устаревшие «future» по MCP/ClickHouse; scorecard DNP3 BETA → PRODUCTION poll-only (ADR-0057); добавлены RU-зеркала 0055–0057 и 0060–0062; снят Dependabot ignore для docx4j.
- Git lifecycle приложения (ADR-0063): Connect / Disconnect / Status / Pull release → deploy / Push tree → PR (GitHub/GitLab Contents + Pulls/MR, PAT в vault, history `source=git` + sha). Вкладка Git в Console. Docs: applications, learn Path B, anti-patterns.
- Binding `target.kind`: неизвестный kind отклоняется, а не молча становится `variable`.
- Канон решения в валидации bundle: `LOGIC_HOST_DEVICE` (функция на DEVICE или SINGLETON blueprint с `targetObjectType=DEVICE`) был ERROR — validate/deploy отвечали `status: ERROR`, и судья агента отправлял рабочее решение на REWORK. Теперь это WARNING с указанием канонического хоста (SINGLETON-хаб или INSTANCE-двойник); деплой не блокируется. Bundle в `examples/` по-прежнему не должны давать `LOGIC_HOST_DEVICE` (`ExamplesBundleValidationTest`). ADR-0060 W1 дополнен.
- В редакторе mixin блок Actions показывает объекты из `GET /api/v1/blueprints/attachments` (фильтр по текущему blueprint): пустой список «нигде не применён», клик по пути, `attachedAt` и merge warnings. `/instances` остаётся только для Upgrade у INSTANCE. В инспекторе объекта Applied blueprints для MIXIN дополняются `attachedAt` / warnings через `?objectPath=`.
- Поля пути объекта: там, где путь уже существующего объекта вводили текстом, стоит выбор из дерева. Это Apply mixin и родитель Instantiate (кнопка «взять выбранный объект»), расписание, цель и триггер SQL-привязки, расписание и источник данных при создании объекта, пути шагов скрипта, BPMN `objectPath` / `workflowPath` / `targetObject`, цель программы процесса, путь действия mimic, пути виджетов и префикс папки в строке алармов. Путь по-прежнему можно вставить с клавиатуры. Выражения, JSON драйвера и путь только для чтения остаются текстом. Удалённый путь federation тоже текст: объект лежит на peer, а не в локальном дереве.

### Исправлено

- Чтение нескольких строк JDBC: точка драйвера `jdbc` сохраняет все строки SELECT, не больше `maxRows` (по умолчанию 100, потолок 1000). Одна колонка — поле `value` в каждой строке. Пустой результат остаётся одной пустой `value`.
- Повторное подключение JDBC: если `connect()` падает не из-за настройки, драйвер `jdbc` сохраняет таймер опроса и снова вызывает `connect()`. Пауза растёт от 5 до 60 секунд. Запрос, который застаёт сессию закрытой, сбрасывает её и ждёт ту же паузу. Сессия, которая после ошибки запроса ещё открыта, остаётся открытой. Имя, которое не резолвится, не повторяется.
- JDBC в локальном наборе драйверов: `syncDevDriverPacks` (набор по умолчанию для `bootRun`) включает `ispf-driver-jdbc`, поэтому диалог создания устройства предлагает `jdbc`.
- Повторное подключение WebSocket: если `connect()` падает не из-за настройки, драйвер `websocket` сохраняет таймер опроса и снова вызывает `connect()`. Пауза растёт от 5 до 60 секунд. Имя, которое не резолвится, не повторяется. Открытый сокет, который просто молчит, остаётся открытым.
- Тип цели blueprint: при создании INSTANCE или MIXIN предлагаются только CUSTOM и DEVICE. Dashboard, workflow, mimic, alert и report больше не в списке; каталог singleton по-прежнему не спрашивает цель.
- Создание устройства: JSON драйвера редактируется в диалоге и сохраняется вместе с объектом. Если первое подключение не удалось, объект не удаляется, ошибка остаётся на вкладке «Драйвер».
- WebSocket subscribe: при `subscribeText` драйвер отправляет текст после connect и раскладывает последний publish в точки (`$.path`, `length` массива, `round:<n>:$.path`). Режим get/set без изменений, если `subscribeText` пуст.
- Free install marketplace на demostand с подписью: при `ISPF_LICENSE_SIGNING_PRIVATE_KEY_PEM` unsigned free-download не подписывался (trusted оставался false) → 403 при `require-signed-bundles=true` (например Building HVAC Reference). Снова trusted для unsigned free-download, чтобы платформа подписала перед verify.
- SCADA mimic: выпадающий список Category (и другие Select/Tooltip редактора) открывался за полноэкранным оверлеем и выглядел «мёртвым» — попапы Ant Design теперь монтируются внутри оверлея.
- Explorer: VISUAL_GROUP в каталогах (Data Sources и др.) открывается списком участников, как корневая папка, а не редактором data source по path-эвристике («Not a data source object»). То же для групп в Operator Apps; path-эвристика больше не перекрывает известный не-editor тип. Состав группы — через контекстное меню дерева («Добавить в группу»).
- pull-from-tree: обновляются `displayName` / `tablePrefix` / `schemaName` из регистрации приложения и `blueprints[]` из registry по имени (round-trip ADR-0063).
- `createdAt` и audit-флаги при загрузке: в `PlatformObject` подставлялся `Instant.now()`, а `bindingAuditEnabled` / `functionAuditEnabled` / `eventJournalEnabled` не восстанавливались — следующий persist затирал `created_at` и мог сбросить флаги. Теперь берётся timestamp из сущности, флаги восстанавливаются, update не затирает уже записанный `created_at`.
- Равенство BINARY / LONG: `DataRecordValues.equal` сравнивал `byte[]` по ссылке (лишние записи historian при CHANGES_ONLY); LONG хранил сырой `Integer`. BINARY сравнивается по содержимому; LONG приводится к `Long`.
- Висячие кавычки в historian / PlatformRef: одиночная `'` или `"` в `unquote` давала `StringIndexOutOfBoundsException` (500). Добавлена проверка длины в парсере и компиляторе historian.
- SQL-привязки без значения: пустой результат, SQL `NULL`, отсутствующая колонка или нечисловое значение записывались как `0` (в привязках приложений — `0` / `""`) и не отличались от настоящего нуля. Теперь цель сохраняет последнее значение с `quality=BAD` (ADR-0025, на трендах — разрыв), а счётчик `ispf.sql_binding.refresh_failures.total{reason}` фиксирует сбой. Числовой текст из текстовой колонки разбирается, а не превращается в `0`. Упавший запрос считается (`reason=query_failed`).
- SQL-привязки: упавший запрос одной привязки больше не останавливает и не откатывает остальные. Привязки дерева по расписанию шли в одной транзакции, поэтому упавший запрос останавливал оставшиеся и откатывал значения, уже записанные предыдущими, хотя дерево в памяти продолжало их показывать. Упавшая привязка приложения обрывала свой прогон по расписанию и пропускала привязки дерева, а обновление по событию останавливалось на первой упавшей привязке. После коммита функции упавший запрос останавливал оставшиеся привязки и доходил до вызвавшего функцию, хотя функция уже закоммичена. Теперь по расписанию каждая привязка выполняется вне общей транзакции; по событию из шины каждая привязка и раньше шла в собственной транзакции. В этих случаях и после коммита функции упавший запрос оставляет последнее значение с `quality=BAD` (`reason=query_failed`), прочие сбои пишутся в лог, остальные привязки выполняются. Деплой и ручное обновление по-прежнему возвращают ошибку; обновление внутри шага workflow по-прежнему идёт в транзакции шага.
- SQL-привязки: чтение списка больше не перезаписывает папку каталога. Каждый тик планировщика (10 с) и каждый вызов функции получали список привязок через ensure каталога, который каждый раз перезаписывал `root.platform.bindings` (рост ревизии, запись `UPDATE_INFO` в аудит конфигурации и событие изменения конфигурации), хотя методы чтения помечены `readOnly`. Эта запись ещё и блокировала строку папки до коммита транзакции вызывающего, поэтому параллельные шаги workflow и вызовы функций ждали друг друга. Каталог создаётся при старте и при upsert; чтение списка только читает (ADR-0033).
- SQL-привязки: значения, обновлённые после коммита функции, сохраняются. Это обновление шло в завершённой транзакции функции, поэтому значения попадали в живое дерево, но не записывались в БД, и после перезапуска возвращались старые значения; новая транзакция там могла бы бесконечно ждать вызвавший шаг workflow, чья транзакция приостановлена в том же потоке. Теперь коммит передаёт обновление в шину изменения объектов, и рабочий поток шины обновляет каждую привязку вне транзакции функции вскоре после возврата вызова, поэтому значения сохраняются. Для одной функции одновременно идёт одно обновление, а коммит во время него запускает его ещё раз, поэтому старый запрос не перезапишет более новое значение. Как и обновление по расписанию, оно больше не проверяет ограничение источника данных тенанта с учётными данными вызвавшего; ограничение проверяется при сохранении привязки. При `ispf.object-change.async-enabled=false` или переполненной очереди автоматизации обновление по-прежнему идёт в вызывающем потоке и попадает только в живое дерево.
- Поток GHSA Dependabot (Netty / source-map-js): транзитивы держали Netty 4.1 ниже 4.1.137.Final и `source-map-js` 1.2.1 в symbol-import / symbol-pack-isa. Корневой `eachDependency` поднимает Netty 4.1 → **4.1.137.Final**, 4.2 → **4.2.18.Final**; в tools override `source-map-js` **1.2.2**. GHSA Moquette просит **0.18.1**, на Maven Central его нет (последний релиз **0.17**, брокер только в тестах) — не пиним. Фикс Kotlin Gradle Plugin только в **2.4.20-Beta1** — не берём.
- Периодические привязки после сбоя: запуск с исключением оставлял `next_run_at` в прошлом, правило срабатывало снова при следующем пробуждении, а после 5 сбоев подряд (часто за секунды) отключалось навсегда — строка расписания удалялась, в `@bindingRules` писалось `enabled=false`. Короткий сбой БД выключал периодические привязки насовсем. Теперь сбой сдвигает `next_run_at` на период, с удвоением при каждом следующем сбое до `max(periodicMs, 5 мин)` (`ispf.binding.periodic.max-backoff-ms`). Правило не отключается; первый успех возвращает обычный период. Свойство `ispf.binding.periodic.max-consecutive-failures` удалено.
- Синглтон из Web Console: `GET /api/v1/singleton-blueprints/{id}/instance` создавал хаб только через `BlueprintEngine`, и binding rules, `sqlBindings`, `alertRules` blueprint не применялись — в отличие от `ensure_singleton_instance` у агента. Теперь оба пути идут через `BlueprintApplicationService.ensureSingletonInstanceWithRules`; сбой вклада — 400 с текстом.
- Скриптовые функции в дереве: `PUT /api/v1/objects/by-path/functions` и `deploy_tree_function` агента сохраняли любое тело скрипта, и неизвестный шаг или отсутствующий `return` всплывали только при вызове. Теперь тело проверяется при сохранении тем же `FunctionScriptValidator`, что и в bundle (400 / `status: ERROR` с текстом шага). Expression, object-query, pulse и Java не затронуты.
- Правила алертов: сбой одного правила больше не останавливает остальные, двойного срабатывания нет. Исключение правила, кроме невычислимого условия и отсутствующего объекта (например, ошибка хранилища), прерывало остальные правила того же изменения переменной или такта опроса, а два воркера могли одновременно оценить одно правило и оба его поднять или перемешать таймеры удержания и защёлки. Теперь каждое правило оценивается под своей блокировкой и изолированно: сбой пишется в лог и считается в `ispf.alert.rule_failures.total{reason=condition|error}` (Системные метрики → «Сбои правил алертов»), остальные правила выполняются, правило не отключается. Изменение состояния, сделанное, пока флашер записывал правило, больше не помечается сохранённым и не теряется — его запишет следующий сброс.
- Знания агента об эталоне MES и хосте функций: плейбук MES, lite-план и walkthrough MES направляли BFF на `root.platform.devices.demo-sensor-01`, а функции эталона живут на SINGLETON-хабе `root.platform.singleton-blueprints.mes-reference-hub-v1`; curl из walkthrough падал. Гайд по функциям деплоил Java `checkThreshold` на DEVICE вопреки P6 (порог → ALERT + CEL). Теперь везде хаб, а Java-пример — вызываемый по запросу `pumpEfficiency` на хабе.
- Дашборд эталона MES: кнопки List / Start / Complete вызывали `mes_*` на `demo-sensor-01` и не находили функции. Виджеты теперь на `mes-reference-hub-v1` (bundle 1.0.2). Alert-правила и журнал событий остаются на устройстве эстакады.
- Cron-триггеры workflow в кластере: опрос брал разовый замок (`tryAcquire`, без фонового продления) и отпускал его после каждого тика, поэтому тик дольше TTL (60 с) позволял другой реплике взять замок и повторно запустить те же workflow. Теперь опрос идёт под липкой арендой `LeaderLock.runIfLeader`, которая продлевается во время тика, и останавливается перед следующим workflow, как только `isHeld` становится false (ADR-0028).
- Нечисловой `telemetryCoalesceMs` больше не считается нулём: опечатка молча выключала схлопывание телеметрии, хотя оператор считал, что окно задано. Теперь такое значение рвёт старт драйвера как ошибка конфигурации; отсутствие, пустое и явное неположительное значение по-прежнему выключают схлопывание.
- `brace-expansion`: npm overrides web-console держали 1.1.18 и 2.1.4, которые попадают в GHSA-6j4f-fj2g-mc7p, GHSA-qhr7-859c-m2p7 и GHSA-q2hr-2g5m-vwhr (переполнение стека и квадратичное раскрытие скобок). Пины теперь 1.1.21 и 2.1.7.
- Битый JSON драйвера больше не превращается в пустую карту: `driverConfigJson` / `driverPointMappingsJson` с ошибкой разбора раньше стартовали устройство без конфигурации и точек. Теперь старт падает с текстом разбора и ставит драйвер в `ERROR`; пустой JSON по-прежнему значит «карт нет».
- Каталоги blueprint: «создать» в instance-types, mixin-blueprints и singleton-blueprints регистрирует blueprint того вида, который задаёт папка. Пустой blueprint больше не спрашивает MIXIN, INSTANCE или SINGLETON. Целевой тип объекта спрашивается только у INSTANCE и MIXIN (DEVICE, CUSTOM, DASHBOARD, WORKFLOW, MIMIC, ALERT, REPORT). Экспорт берёт вид каталога; у singleton экспорт из объекта не предлагается. `GET /api/v1/blueprints/by-name/{name}` для отсутствующей строки реестра отвечает 404, а редактор пишет, что узел дерева создан как обычный объект.
- Создание объекта в devices: в списке типов DEVICE, CUSTOM и визуальная группа. Типы экземпляров под devices по-прежнему только DEVICE.
- Невычислимое условие правила тревоги считалось ложью: опечатка и честный «порог не выполнен» выглядели одинаково, тревога молча не взводилась. Теперь `conditionExpr` / `deactivateExpr` с `ExpressionException` дают отказ этого правила с текстом выражения (остальные правила в том же fan-out продолжают); посчитанная ложь по-прежнему не взводит; сиротский отсутствующий target по-прежнему soft-disable.
- Старт binding: правило, упёршееся в лимит цепочки, роняло весь сервер из `ApplicationReadyEvent`. Теперь этот объект пишется в лог и пропускается. Периодические правила так уже делали. На демостенде это был `root.platform.singleton-blueprints.doom`.
- Admin Copilot: открытие панели каждый раз начинало новый чат, поэтому закрытие выбрасывало разговор. Кнопка AI и крестик теперь только прячут и возвращают тот же диалог. Сбрасывает его кнопка «Новый чат».
- ИИ-помощник оператора: закрытие и так оставляло диалог. В шапке появилась кнопка «Новый чат» — она очищает сообщения и сессию; крестик по-прежнему только прячет панель.
- Невычислимое условие потока exclusive gateway считалось ложью: опечатка и честный `false` вели на default-ветку. Теперь это отказ шага с текстом выражения; посчитанная ложь по-прежнему идёт к следующему/default потоку; пустое условие по-прежнему безусловный переход.
- Невычислимое выражение фильтра событий считалось промахом (`false`): опечатка и честный отказ выглядели одинаково, `GET /api/v1/events?filterPath=` / `?expr=` отдавал пустую выборку. Теперь это ошибка применения фильтра с текстом выражения; посчитанная ложь по-прежнему отбрасывает событие; пустое выражение по-прежнему не сужает по CEL.
- Вход invoke: клиентская схема с полями подменяла `inputSchema` дескриптора, и во вход функции попадали лишние поля и типы клиента. Теперь каждая строка проецируется на `inputSchema` (лишнее отбрасывается, типы приводятся, пропущенное значение заполняется как при приведении в скрипте). События, запись драйвера и federation по-прежнему принимают схему клиента.
- Поле `INTEGER`: правило и выход скрипта усекали дробь через `intValue()` (`1.9` → `1`), значения вне диапазона `int` молча оборачивались; `DataRecord` принимал только `Integer` и отвергал `Long` в диапазоне. Общий `IntegerValues.requireInt` принимает целое в диапазоне `int` (включая `Long`) и отвергает дробь и выход за диапазон на всех трёх путях.
- Ошибка выражения правила маскировалась под пустой результат: `BindingExpressionEvaluator` глотал `ExpressionException`, движок писал только «Expression returned empty», цель не менялась. Теперь невычислимое выражение рвёт пересчёт с текстом выражения и сообщением движка; пустое тело по-прежнему значит «нечего считать».
- Правила привязки показывают сбой: упавший `call()` / `queryScalar()` / `queryRows()` / `fire()`, невычислимое условие или обрыв цепочки по лимиту проходов/глубины выглядели успехом или честной ложью. Теперь это ошибка пересчёта с путём и причиной; вложенный `call()` во время уже идущего вызова запрещён; посчитанная ложь и пустое условие без изменений.
- Запросы по объектам: пустая/нечисловая ячейка в сводке больше не считается нулём, сбой колонки историка больше не маскируется пустой ячейкой. Пустые пропускаются (настоящий `0` остаётся), нечисло и ошибка историка валят запрос (отказ ACL члена по-прежнему пропускает поле); `min` / `max` / `avg` без чисел — ошибка, а не фейковый `0`. `queryScalar` / `queryRows` больше не принимают JSON в кавычках за путь переменной из‑за `/` внутри `"path":"…"` — кавычки снимаются до выбора ref vs JSON.
- Java-функции: при `bootRun` в `javac` попадает манифестный `Class-Path` единственного classpath-jar; ответ invoke приводится к `outputSchema`, как у скрипта. `FunctionScriptValidator` принимает шаги Object Query, которые исполнитель уже умел (`queryRows`, `scan_objects`, `for_each_row`, `apply_query_patch`), вместо «Unknown script step type» при сохранении.
- Удаление `DEVICE` останавливает драйверы под путём (включая потомков); сиротский `stop` / poll больше не требуют узел в дереве.
- BPMN-таймеры (boundary и intermediate catch) срабатывают сами через leader-locked `WorkflowDueTimerScheduler` (`ispf.workflow.timer-poll-ms`, по умолчанию 2 с); ручной endpoint остаётся. После прерывающего boundary timer (`cancelActivity=true`) при сохранении инстанса закрываются «осиротевшие» `OPEN`/`CLAIMED` строки work-queue, чей узел больше не pending. Сбой `ispf:function` при complete user task теперь отклоняет complete через `WorkflowException`, а не только логируется с закрытием задачи.
- Поле `DOUBLE` принимает любое конечное число как дробь (в т.ч. JSON-целые больше 32 бит).
- Драйвер `flexible` по UDP: `exchangeUdpBytes` собирал `DatagramPacket` через
  `InetSocketAddress.createUnresolved(...)`, который JDK отвергает (`IllegalArgumentException:
  unresolved address`) — любой UDP-обмен падал до отправки запроса. Адрес теперь резолвится;
  покрыто UDP-loopback в новом `FlexibleDeviceDriverTest`.
- Marketplace install: символ/UI/analytics/bundle — только configurator; operator → 403.
- Driver `runtime/write`: учитывает `writeRoles` переменной точки (иначе object `WRITE`).
- Alert rules / event filters / correlators: мутации требуют object `WRITE` ACL; list/get — `READ`.
- Data sources / SQL bindings: мутации требуют object `WRITE` ACL; чтение — `READ`.
- Driver runtime: мутации устройства требуют object `WRITE` ACL; status/browse/poll — `READ`;
  загрузка shared catalog — configurator.
- Система → Настройки: запись sensitive (`ai.api-key`) из UI; кнопка перезапуска сервера (`POST /runtime-settings/restart`).
- AI Studio чат: nginx HTML 404 при вызове LLM — host-only `base-url` теперь получает `/v1`, HTML шлюза заменяется подсказкой с URL запроса.
- Runtime settings из UI снова применяются ко **всем** ключам каталога (не только AI): Boot 4 не читал старый SPI EnvironmentPostProcessor, yaml/env затирали `runtime-settings.properties`. Профиль `local` больше не пинит lab LLM URL.
- Auth logout AuthZ: `POST /api/v1/auth/logout` снова `permitAll` (операторы могут отзывать Bearer).
- Marketplace `mqtt-temperature`: H2-совместимый SQL как в lab bundle.
- Modbus TCP/UDP/RTU `readConfig`: сначала `configuration()`, затем переменные устройства (fix bind host/port из `driverConfigJson`).

### Добавлено

- Web Console: два модуля по 2000+ строк разбиты на реестры (поведение не менялось):
  `ispfSheetEval.ts` (2166 строк) → фасад 45 строк над `sheetEvalCore` / `Tokenizer` / `Parser` /
  `Functions` и шестью реестрами функций по категориям; if-цепочка из 118 веток стала таблицами
  `Record<string, SheetFunction>`; characterization-тест воспроизводит 135 формул со значениями,
  снятыми с прежней реализации. `widgetEditorFields.tsx` (2492 строки) → диспетчер 31 строка над
  реестрами `widgetTypeFields{Display,Chart,Data,Layout}.tsx` по типу виджета; тест проверяет,
  что реестр покрывает ровно 43 типа старого `switch`, и монтирует каждый рендерер.
- Критерий доказательности зрелости драйверов (F-03): `DriverProductionMatrixTest` проверяет
  каждую запись `PRODUCTION` механически (`DriverMaturityEvidence`): ≥ 100 строк кода драйвера без
  комментариев, тест `*Driver*Test`, который гоняет сам драйвер, и проверяемый peer (fixture
  interop-lab, эмулированный peer в тесте или драйвер без транспорта). BETA-записи, проходящие
  критерий, должны быть перечислены в `BETA_BY_DECISION` с причиной. `icmp`, `smb`, `wmi` понижены до
  **BETA** (156 PRODUCTION / 6 BETA); у `modbus-udp`, `flexible`, `webhook` появились настоящие
  loopback-тесты драйвера вместо тестов парсера. `tools/driver-readiness-audit.py` даёт одинаковый
  вывод на любой ОС (POSIX-пути, детерминированный выбор теста).
- Типизированные исключения драйверов в top-20 industrial (F-05): все 204 места `throw new
  DriverException(...)` в `virtual`, `mqtt`, `modbus-tcp/rtu/udp`, `opcua`, `opcua-server`, `snmp`, `bacnet`,
  `s7`, `http`, `flexible`, `iec104`, `iec104-server`, `dnp3`, `dlms`, `ethernet-ip`, `opc-da`, `opc-bridge`,
  `gps-tracker` теперь объявляют `DriverErrorKind` (`DriverTransient` / `DriverConfiguration` /
  `DriverPermanent` / `DriverUnsupportedOperationException`) — `ispf.driver.errors.total{kind}` и статус
  драйвера перестают показывать `unclassified` для них. `DriverTypedExceptionsTest` защищает паки от регресса.
- Error Prone на каждом `javac`: `net.ltgt.errorprone` 5.1.1 / `error_prone_core` 2.50.0 во всех Java-модулях,
  ERROR-паттерны валят компиляцию. Восемь паттернов поднято из WARNING в ERROR после того, как sweep исправил
  все вхождения (`DefaultCharset`, `StreamResourceLeak`, `NonAtomicVolatileUpdate`, `OrphanedFormatString`,
  `ArgumentSelectionDefectChecker`, `AlreadyChecked`, `DuplicateBranches`, `MissingOverride`); среди правок —
  байты MQTT publish / Basic-auth / DLMS больше не зависят от default charset JVM, закрыты потоки `Files.walk`,
  гоночные `volatile`-счётчики в тестовых фикстурах, мёртвые условия в `PlatformUserService` /
  `EventCorrelatorService`. `-Pispf.errorprone=false` для быстрой локальной итерации; см.
  [testing § Статический анализ](testing.md).
- Ночной гейт уязвимостей зависимостей: `./gradlew cyclonedxBom` собирает один CycloneDX SBOM по `runtimeClasspath`
  всех модулей; job `dependency-vulnerabilities` в nightly сканирует его Trivy и падает на исправимых
  CRITICAL/HIGH (полный отчёт и SBOM — артефакт). Первый прогон закрыт пинами Tomcat 11.0.26, Netty 4.2.18 для
  драйвера Neo4j, Bouncy Castle 1.86, lz4-java 1.11.3, commons-configuration2 2.15.1 — все внесены в реестр
  пинов ADR-0059 с условиями снятия.
- Бенчмарк синка путей ObjectManager + аудит `synchronized` (F-08): `ObjectManagerPathSyncBenchmarkTest`
  прогоняет 8 followers × 20 синков по разным путям через монитор экземпляра (до F-08) и через текущий
  RW-лок + per-path монитор: **в 8,2 раза быстрее** (402,9 → 49,0 мс при имитации DB round-trip 2 мс); тест
  требует ≥ 2×, чтобы разделение не откатилось незаметно. Все 76 оставшихся `synchronized` в `ispf-server`
  просмотрены — других мониторов на весь экземпляр на горячем пути нет; один пункт «watch»
  (`RecentEventCache`, сканы на чтение). Отчёт: `docs/evidence/quality/2026-09-20-synchronized-audit.md`.
- Крупные сервисы сервера разбиты на компоненты (API без изменений):
  `ApplicationBundleDeployService` 1459 → 674 строк (`BundleTreeArtifactsApplier`,
  `BundleArtifactDeployers`, `BundleOperatorUiSync`); `WorkflowService` 1329 → 996
  (`WorkflowTaskExecutor`, `WorkflowInstanceStatePublisher`, общий `resumeWaitingInstance`/`finishStep`
  вместо пяти копий цикла «загрузить → шаг движка → сохранить/опубликовать»);
  `ReportService` 1183 → 830 (`ReportSqlQuery`, `ReportTableExport`, `TreeVariablesReportRows`).
  Новые тесты: `WorkflowTaskExecutorTest`, `ReportTableExportTest`.
- Lint-гейт Web Console на нуле предупреждений: `npm run lint` с `--max-warnings 0` (было 180);
  исправлены все `exhaustive-deps`, `no-non-null-assertion` и `only-export-components`
  (хуки контекстов и хелперы вынесены в соседние `.ts`-модули, `!` заменён на `required()`).
- Опциональный модуль Parquet-экспорта `packages/ispf-export-parquet` (parquet-mr/Avro/hadoop вынесены из `ispf-server`, SPI `HistoryParquetExporter` в `ispf-core`); `-Pispf.exportParquet=false` собирает сервер без него — `format=parquet` отвечает 501, cold archive — `skipped` (ADR-0059 §4).
- Гейт покрытия JaCoCo: `./gradlew coverageVerify` (CI pr-fast) падает при снижении LINE/BRANCH
  покрытия модуля ниже порога из `coverageFloors` (корневой `build.gradle.kts`); пороги только повышаются.
- Пакетный invoke функций (`POST .../functions/invoke-batch`) и «Подтвердить все» в alarm bar.
- Поиск по полному дереву объектов в Web Console (#204).
- CEL-фильтр ленты журнала событий (#205).
- Гранулы historian для auto-бакетов графиков (#207).
- OPC UA Sign / SignAndEncrypt + PKI trust lists (#208).
- Пакетная очистка журнала: `POST /api/v1/events/journal/purge` (#211).
- Внутренний engineering security review 2026-09-09 (defensive; **≠ G-01**).
- Enterprise L tooling в `tools/historian-scale/`: seed/count history-enabled,
  `GET /history-enabled-count`, gate считает переменные (не `/tags` binding rules).
- `npm run pwa:offline-field-soak` — lab 2h CDP offline soak.
- **OT Trust Wave 2** — `redis`, `mitsubishi-slmp`, `yaskawa-memobus`, `sparkplug-b`: STUB → **PRODUCTION**
  (реальные кодеки + loopback-тесты); evidence `docs/evidence/ot-trust/2026-09-05-wave2-codec-promotion.md`.

### Docs

- **Quality hold** — черновик письма G-01, чеклист dogfood Web Console, заметка ACL-аудита. Prep ≠ pass.
- MQTT: wire = **3.1.1**; MQTT 5 — non-goal (#209). Nested dashboards: inheritContext (#206).
- **Внешняя AI IDE / hosted SPA** — how-to Cursor/VS Code: MCP, BFF, Vite `base`, ui-pack. Хаб [`docs/ru/external-ide.md`](external-ide.md) (канон EN [`docs/en/external-ide.md`](../en/external-ide.md)).
- **OT Trust BL-140 lab soak pull 2026-09-10…14** — P1/P2/P3 `pass: true` / RUNNING; закрывает SSH-блокер [#212](https://github.com/iot-solutions-ru/ispf/pull/212). Lab ≠ field / не OT 10/10. Evidence `docs/evidence/ot-trust/2026-09-14-bl140-lab-soak-pull.md`.
- **OT Trust BL-140 lab soak stopped** — остановка 2026-09-14; P-OT учтён (lab); таймеры сняты. Не field Done / не OT 10/10. Evidence `docs/evidence/ot-trust/2026-09-14-bl140-lab-soak-stopped.md`.
- **OT Trust BL-140 Pilot #1 soak day 2** — auto soak-check 2026-09-07 06:00 MSK pass. Evidence `docs/evidence/ot-trust/2026-09-07-bl140-pilot1-day2.md`.
- **OT Trust BL-140 Pilot #1 C5 + daily soak check** — disconnect/reconnect на lab VLAN; `tools/ot-trust/pilot1-modbus-soak-check.py` + timer 06:00 MSK. Не field Done / не OT 10/10. Evidence `docs/evidence/ot-trust/2026-09-06-bl140-pilot1-c5-disconnect.md`.
- **OT Trust BL-140 Pilot #1 lab day 1** — площадка `lab-ot-vlan-192.168.100`; Modbus peer `:1502`; 50 тегов RUNNING; write+historian; journal day 1. Не field Done / не OT 10/10. Evidence `docs/evidence/ot-trust/2026-09-06-bl140-pilot1-lab-day1.md`.
- **OT Trust BL-140 Pilot #1 kickoff** — полевой prep-пакет Modbus: чеклист C1–C6 + intake площадки, soak-журнал. Evidence `docs/evidence/ot-trust/2026-09-06-bl140-pilot1-kickoff.md`.
- **OT Trust BL-141 GPS tracker fixture** — NMEA TCP listener stand-in + feed→`/last` smoke (compose **14/20**). Evidence `docs/evidence/ot-trust/2026-09-06-bl141-gps-tracker-fixture.md`.
- **OT Trust BL-141 Modbus RTU fixture** — RTU ADU over TCP + FC6/FC16→FC3 smoke (compose **13/20**). Evidence `docs/evidence/ot-trust/2026-09-06-bl141-modbus-rtu-fixture.md`.
- **OT Trust BL-141 S7 SoftPlc fixture** — SoftPlc ISO-on-TCP `:102` + REST DB1 REAL @80 (compose **12/20**). Evidence `docs/evidence/ot-trust/2026-09-06-bl141-s7-fixture.md`.
- **OT Trust BL-141 DNP3 fixture** — stdlib TCP outstation + integrity-poll smoke (compose **11/20**, poll-only ADR-0057). Evidence `docs/evidence/ot-trust/2026-09-06-bl141-dnp3-fixture.md`.
- **OT Trust BL-141 Modbus UDP fixture** — stdlib MBAP-over-UDP peer + FC6/FC16→FC3 smoke (compose **10/20**). Evidence `docs/evidence/ot-trust/2026-09-06-bl141-modbus-udp-fixture.md`.
- **OT Trust BL-141 DLMS fixture** — stdlib TCP WRAPPER peer + SET/GET smoke (compose **9/20**). Evidence `docs/evidence/ot-trust/2026-09-06-bl141-dlms-fixture.md`.
- **OT Trust BL-141 EtherNet/IP fixture** — stdlib CIP UCMM peer + Write/Read Tag smoke (compose **8/20**). Evidence `docs/evidence/ot-trust/2026-09-06-bl141-ethernet-ip-fixture.md`.
- **OT Trust BL-141 IEC 104 fixture** — stdlib IEC 60870-5-104 TCP outstation + smoke (compose **7/20**). Evidence `docs/evidence/ot-trust/2026-09-06-bl141-iec104-fixture.md`.
- **OT Trust BL-141 BACnet fixture** — stdlib BACnet/IP UDP lab agent + Read/WriteProperty smoke (compose **6/20**). Evidence `docs/evidence/ot-trust/2026-09-06-bl141-bacnet-fixture.md`.
- **OT Trust BL-141 fixture depth** — SNMP + HTTP lab docker fixtures + smoke (compose **5/20**); stdlib agents; self-test без docker. Evidence `docs/evidence/ot-trust/2026-09-06-bl141-snmp-http-fixtures.md`.
- **OT Trust post-merge honesty** — после Waves 1–11 / каталог **162/162** (#144): lab ≠ field; inventory TOP-20 docker fixtures; дальше глубина BL-141 + plant soaks. Evidence `docs/evidence/ot-trust/2026-09-06-post-merge-lab-vs-field.md`.
- **OT Trust Wave 3** — 13 clean-room кодеков → PRODUCTION (ADS/MELSEC/MQTT-SN/NATS/KNX/…); без GPL и проприетарных SDK.
- **OT Trust — поднятие готовности всех 162 паков** — stub-kit **v0.2** (TCP probe + memory loopback) +
  contract-тесты на каталог STUB → метка аудита **`STUB_LAB`** (без фейкового PRODUCTION);
  `tools/driver-stubs/raise-stub-readiness.py`.
- **OT Trust — аудит всех 162 драйверов** — `tools/driver-readiness-audit.py`, отчёт
  `docs/evidence/ot-trust/driver-readiness.md` (honesty: matrix ↔ packs).
- **OT Trust Wave 1 hardening** — writable Modbus fixture; FC6/FC16 smoke; writePoint gate; lab day-1 journal.
- **OT Trust Wave 1** — снят парк P-OT; ADR-0057 (DNP3 PRODUCTION poll-only); evidence `docs/evidence/ot-trust/`.
- G-01 pen-test prep (углублённо+): RoE/опросник EN, расширенные кейсы, шаблоны case-results/evidence-index, preflight (OpenAPI status + headers); [pen-test-prep.md](pen-test-prep.md); SOW [pen-test-scope.md](pen-test-scope.md); ADR-0056 WebAuthn/IdP MFA (BL-194 Proposed).
- Доска parked: [parked-backlog.md](parked-backlog.md); Enterprise L lab PASS (50k / 1B / multi-tag) в `docs/evidence/historian-scale/`.
- Enterprise L playbook → `tools/historian-scale/`; Historian JVM archive.

## [0.9.207] - 2026-09-01

### Исправлено

- Разбиение SQL по `;` в однострочных batch-миграциях (quoted literals).
- H2-совместимые типы в `lab-mqtt-temperature` и `mini-tec`.
- Bundle suite: import только при strict `OK`.

### Docs

- Scorecard pin demostand **0.9.207**.

## [0.9.206] - 2026-09-01

### Исправлено

- Migration applyPending scoped по dataSource (без cross-app pollution).
- H1-full: compensating cleanup при FAILED/PARTIAL без active snapshot.

### Docs

- Scorecard pin demostand **0.9.206**.

## [0.9.205] - 2026-09-01

### Исправлено

- H1-lite: честный статус deploy (`OK`/`PARTIAL`/`FAILED`); marketplace и AI
  playbook больше не форсят `OK`; active snapshot только после успешного
  `syncApplicationTree`.

### Docs

- Scorecard pin demostand **0.9.205**.

## [0.9.204] - 2026-08-31

### Исправлено

- Periodic binding disable после N consecutive failures (default 5).

### Docs

- HMI live FPS re-smoke demostand 0.9.203 (60 FPS, 517 WS updates).

## [0.9.203] - 2026-08-31

### Исправлено

- Workflow trigger index prune после ObjectNotFound.
- SQL binding orphan auto-disable (tree + app).

### Docs

- Scorecard pin 0.9.202; CEL + AI re-soak evidence.

## [0.9.202] - 2026-08-31

### Исправлено

- Analytics scheduler retry loop; workflow trigger soft-fail; binding schedule advance;
  orphan alert disable-once; process program / analytics quality soft-fail; boot order H8;
  metrics probe + derived-tag idle gates.

### Изменено

- Corrupt roles JSON → WARN log; agent saveTurn @Transactional; platform scheduler fail log.

## [0.9.201] - 2026-08-30

### Исправлено

- Idle gate для platform schedule / process program / workflow retry+cron.
- Orphan alert auto-disable вместо WARN каждый poll.

### Изменено

- `objectTree.ready` в platform metrics; docs для `ispf.object_tree.ready`.

## [0.9.200] - 2026-08-30

### Исправлено

- Self-diagnostics bootstrap: INTEGER zero без ternary-promotion в Double.

## [0.9.199] - 2026-08-30

### Исправлено

- Alert soft-fail + idle gate до `ObjectManager.isInitialized()`.
- Periodic binding `fireDue` удаляет stale schedule при ObjectNotFound.

### Добавлено

- Prometheus gauge `ispf.object_tree.ready`.

## [0.9.198] - 2026-08-30

### Исправлено

- Analytics tag catalog не сканирует `@bindingRules` до `ObjectManager.isInitialized()`.

## [0.9.197] - 2026-08-30

### Исправлено

- Historian/periodic `@bindingRules` только для существующих object_nodes.
- Cascade disable SQL bindings при DELETE объекта.
- UTF-8 mojibake в AI agent UI-строках.
- Prometheus gauge `ispf.websocket.clients`.

## [0.9.196] - 2026-08-30

### Исправлено

- MEMBER ACL на tree-variables reports (API/agent/export); CEL smoke evidence 0.9.195.

## [0.9.195] - 2026-08-30

### Исправлено

- Scheduler idle gate — periodic/application SQL/analytics ждут `ObjectManager.isInitialized()`.
- SQL binding soft-fail — отсутствующий target → warn + skip.
- Legacy `root.users.<user>` → `root.platform.security.users.<user>` при syncUser.

## [0.9.194] - 2026-08-30

### Исправлено

- **WebSocket `/ws/objects`** — local `JwtDecoder`/`example.invalid` больше не роняет handshake (500 + log spam); opaque platform tokens не идут в JWT decode.

### Ранее Unreleased

- CI nightly ghost failures на push в `main` — лёгкий `push-ack`, тяжёлые job только schedule/dispatch.
- Live FPS gate на реальном operator mimic + evidence demostand 0.9.193.

## [0.9.193] - 2026-08-30

### Исправлено / изменено

- Общий `parsePrivateKey` для PEM signing; docs honesty Post-S33.

### Изменено

- Версия платформы **0.9.193**.

## [0.9.192] - 2026-08-30

### Исправлено

- **PEM в EnvironmentFile** — signing/verify терпят литеральные `\n`
  (AI apply 503 `Illegal base64 character 5c`); VPS enable script пишет
  single-line PEM.

### Evidence

- Soft re-soak demostand **0.9.191** HVAC/MES/SCADA (~19s, signed).

### Изменено

- Версия платформы **0.9.192**.

## [0.9.191] - 2026-08-30

### Исправлено

- **BL-154: остаток Object Query/function/binding** — interactive invoke/evaluate
  в `MEMBER`; OQ omit denied live/historian; ref write / script bridge ACL;
  backup admin-only regression.
- CI nightly больше не стартует на каждый push в `main` (только schedule + dispatch).

### Изменено

- Версия платформы **0.9.191**.

## [0.9.190] - 2026-08-30

### Исправлено

- **BL-154 trusted-channel close** — `MEMBER` ACL на analytics, agent, WebSocket,
  editor, expression, Haystack/Brick.
- **Federation tunnel on-behalf-of** — делегированный principal; anonymous
  value/history запрещены.
- **HTTP peer on-behalf-of (G-05)** — заголовки `X-ISPF-On-Behalf-Of-*`,
  пересечение ролей канала ∩ claimed (без escalation).
- **Hub federated proxy fail-closed** — omit remote-only vars без local ACL;
  proxy write без local var → 403 (кроме admin).

### Изменено

- Версия платформы **0.9.190**; обновлены security/federation/compliance docs.

## [0.9.189] - 2026-08-30

### Добавлено

- **Формальная верификация CEL** (продуктовый gate, ADR-0055): unsatisfiable / tautology,
  equivalence, runtime-настройки, REST `/expressions/verify` (+ equivalence),
  AI-tool `verify_cel_condition`, enforce на apply алертов/bindings.
- **Design-time gate для BPMN workflow** — условия sequence flow на `saveBpmn` / activate.
- **Historian formal rewrite** — `avg`/`live`/… → коррелированные `self.__histN` для SMT.
- **97 protocol stub-драйверов** отдельными packs (Apache-2.0, STUB) — каталог **162** packs.
- Корневой Keep a Changelog + это русское зеркало.

### Изменено

- CEL **0.14.0**; protobuf-java **4.36.0**.
- Dependabot: Spring Boot 4.1.1, Gradle 9.7.1, web-console npm и др.
- **`@vitejs/plugin-react` → 6.1.0** (+ `.npmrc` `legacy-peer-deps=true`).
- Context pack парсит полный каталог драйверов из docs.
- Версия платформы **0.9.189**.

### Исправлено

- V89 `random_uuid` на H2 (placeholder block comment).
- Парсер catalog в `tools/ai-pack/build.py` после переписывания `drivers.md`.

## [0.9.188] - 2026-08-25

### Добавлено

- Signed bundles / VPS evidence; MES GA smoke; Flyway V89 для PostgreSQL.

### Исправлено

- Проверка `contentSha256` лицензии бандла по raw JSON.

### Изменено

- Версия платформы **0.9.188**.
