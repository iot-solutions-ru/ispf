> **Язык:** русская версия. Английский оригинал: [en/ai-development.md](../en/ai-development.md).

# ИИ-студия, агент дерева объектов и адаптер MCP

> **Статус:** Beta — встроенная ИИ-студия, пакет знаний `ContextPack`, пошаговый агент дерева объектов и протокол MCP для внешних IDE. Метки зрелости: [doc-status.md](doc-status.md).

ISPF включает встроенные средства автоматизации разработки решений с помощью языковых моделей (LLM). ИИ-агент не пишет произвольный Java-код в ядро сервера: он читает структурированную базу знаний платформы (`ContextPack`) и собирает решение штатными механизмами ISPF — создаёт узлы в дереве объектов, настраивает шаблоны, правила расчёта, тревоги и дашборды или формирует проверенный пакет `bundle.json`.

**Связанные разделы:** [Работа с ИИ-агентом и генератором решений](ai-agent.md) · [Разработка React-интерфейсов во внешней IDE (Cursor / VS Code)](external-ide.md) · [ADR-0004](decisions/0004-ai-artifact-generation-gates.md) · [ADR-0005](decisions/0005-tree-first-ai-agent.md) · [ADR-0051](decisions/0051-poka-yoke-constraints-over-guards.md).

---

## 1. Архитектура подсистемы ИИ

| Модуль / компонент | Расположение в коде | Назначение |
|--------------------|---------------------|------------|
| Интерфейс провайдера (`LlmProvider` SPI) | `packages/ispf-ai-api`, `ispf-ai-openai-compatible`, `ispf-ai-ollama` | Подключение внешних и локальных языковых моделей (OpenAI-совместимые API, Ollama) |
| Пакет знаний (`ContextPack`) | `ai/context/`, `tools/ai-pack/build.py` | Скомпилированный справочник схем `bundle.json`, шагов скриптов, виджетов, драйверов, примеров и фрагментов документации |
| Реестр инструментов (`AiToolRegistry`) | `com.ispf.server.ai.tool.AiToolRegistry`, `/api/v1/ai/tools/**` | Каталог типизированных инструментов платформы и проверка пакетов |
| ИИ-студия (`AI Studio`) | Вкладка **ИИ-студия** в `apps/web-console` | Рабочее место администратора: чат с агентом, генерация `bundle.json`, настройки модели и метрики |
| Пошаговый агент дерева (`TreeFirstAgentService`) | `packages/ispf-ai-agent`, `/api/v1/ai/agent/**` | Выполнение многошаговых задач непосредственно в дереве объектов с сохранением сессии в PostgreSQL |
| Адаптер MCP | `com.ispf.server.ai.mcp.*`, `/api/v1/ai/mcp` | Предоставление тех же инструментов внешним средам разработки (Cursor, VS Code, Claude Desktop) по протоколу MCP |

---

## 2. Пакет знаний платформы (`ContextPack`)

Пакет знаний собирается из актуальных кодовых реестров, документации и эталонных примеров `examples/*/bundle.json` (флаг `--check` проверяет отсутствие расхождений с кодом без перезаписи файлов; `--output <путь>` пишет единичный артефакт):

```bash
python tools/ai-pack/build.py --check
python tools/ai-pack/build.py --output /tmp/ispf-context-pack.json
```

`bootRun` и тесты собирают свежий пакет в `build/generated/ai/context-pack.json` и кладут его в classpath. Закоммиченные копии они не меняют. Запуск из IDE без Gradle читает закоммиченный файл, он может отставать от ветки. Pull request не должен их коммитить. Workflow [Context pack](../../.github/workflows/context-pack.yml) перезаписывает обе копии при ручном запуске (`workflow_dispatch`), когда меняется содержимое, а не только `generatedAt` и `contentSha256`. На теге релиза workflow не запускается: пакет для JAR тега собирает Gradle из этого тега. Если `main` отклоняет `GITHUB_TOKEN`, нужен секрет `CONTEXT_PACK_TOKEN` (PAT или токен GitHub App). Pull request через `GITHUB_TOKEN` workflow не открывает: у такого запроса не запускается CI.

Закоммиченные копии (один документ, они совпадают побайтно):

- `ai/context/generated/ispf-context-pack.json`
- `packages/ispf-ai-agent/src/main/resources/ai/context-pack.json`

Файл на classpath содержит:
- автоматически извлечённые из реестров сервера и консоли `bundle.json` (`bundle.schema.json` / `BundleManifest`), шаги скриптовых функций (`FunctionScriptValidator` / `FunctionScriptEngine`) и типы виджетов (`BundleManifestValidator` / `dashboard.ts`);
- каталог драйверов (`driverCatalog`, включая `maturity`, `readiness`, `evidence`, `capabilities`), список возможностей (`featureIndex`) и сводки примеров (`exampleSummaries`);
- разбитую на фрагменты документацию (`docChunks`) с векторными и лексическими индексами для гибридного поиска (`search_context`, [ADR-0077](../en/decisions/0077-contextpack-hybrid-retrieval.md)).

### Автоматическая сводка о сервере (`PlatformBriefingService`)

На каждом ходе агент получает компактный **Knowledge index** (число и id загруженных драйверов, счётчики виджетов/примеров, указатели на тулы). Полный справочник (построчный список драйверов, examples, featureIndex) — по умолчанию только на первом ходе; живой снимок дерева обновляется всегда. Каталожные тулы (`list_drivers`, `get_widget_catalog`, `list_object_blueprints`) перед окном LLM уплотняются; `get_example_bundle` сохраняет тела секций, если задан `sections`. В историю уходят текст пользователя и короткое summary ассистента — не сырой JSON тулов.

```yaml
ispf:
  ai:
    briefing-max-chars: 32768
    briefing-every-turn: false   # true = полный static dump каждый ход; по умолчанию полный dump только на первом
```

---

## 3. REST API проверки и генерации пакетов (`/api/v1/ai/tools/**`)

| Метод и путь | Назначение |
|--------------|------------|
| `GET /api/v1/ai/tools/context-pack` | Метаданные пакета знаний и живая сводка по серверу |
| `POST /api/v1/ai/tools/context-pack/refresh` | Сброс кэша пакета знаний и обновление живого снимка (роль `admin`) |
| `POST /api/v1/ai/tools/validate-bundle` | Полная проверка `bundle.json` без записи в БД |
| `POST /api/v1/ai/tools/dry-run-deploy` | Пробный прогон установки со списком изменений (`wouldApply`) |
| `GET /api/v1/ai/models` | Список доступных моделей от подключённого LLM-провайдера |
| `POST /api/v1/ai/bundles/generate` | Генерация `bundle.json` по текстовому описанию с автоматической проверкой |

Все вызовы инструментов записываются в журнал аудита `ai_tool_audit` (с возможностью выгрузки в CSV через `GET /api/v1/ai/agent/sessions/{id}/audit?format=csv`).

---

## 4. Пошаговый агент дерева объектов (`/api/v1/ai/agent/**`)

Агент работает по циклу **планирование → вызов инструментов → проверка результата** (до `ispf.ai.agent-max-steps` шагов за один ход, по умолчанию `256`).

- **Многоходовые сессии в БД:** диалоги сохраняются в таблицах `agent_sessions` и `agent_turns` в PostgreSQL (срок хранения по умолчанию 24 часа, `ispf.ai.agent-session-ttl-hours`). Перезапуск сервера или закрытие вкладки браузера не прерывает работу — состояние диалога восстанавливается автоматически.
- **Режим вопроса (`Ask`):** если пользователю нужна только консультация или проверка без изменения объектов, агент работает в режиме чтения без запуска планировщика изменений.

### Методы управления сессиями агента

| Метод и путь | Назначение |
|--------------|------------|
| `GET /api/v1/ai/agent/tools` | Каталог инструментов платформы и их JSON-схемы |
| `POST /api/v1/ai/agent/sessions` | Создать новую сессию чата |
| `GET /api/v1/ai/agent/sessions/{id}` | Загрузить историю сообщений и шагов сессии |
| `GET /api/v1/ai/agent/sessions/{id}/progress` | Живой прогресс выполняющегося хода (`running`, `steps[]`) |
| `POST /api/v1/ai/agent/sessions/{id}/messages` | Отправить задание агенту |
| `POST /api/v1/ai/agent/sessions/{id}/cancel` | Остановить выполняющийся ход |
| `DELETE /api/v1/ai/agent/sessions/{id}` | Удалить сессию |
| `GET /api/v1/ai/agent/sessions/{id}/trace` | Подробная трассировка шагов с задержками и расходом токенов |
| `GET /api/v1/ai/agent/metrics` | Сводная статистика работы агента за выбранное число дней |
| `POST / GET / DELETE /api/v1/ai/agent/sessions/{id}/documents` | Прикрепление текстовых регламентов и ТЗ к сессии чата |

### Основные инструменты агента

| Инструмент | Что делает |
|------------|------------|
| `search_context` | Гибридный поиск по документации, примерам, драйверам и функциям |
| `list_drivers`, `get_driver_help` | Поиск драйвера в каталоге и чтение справки по его параметрам |
| `list_examples`, `get_example_bundle` | Просмотр эталонных пакетов решений (`examples/*`) |
| `list_objects`, `get_object`, `search_objects` | Обзор и поиск узлов в дереве объектов |
| `ensure_singleton_instance`, `instantiate_instance_type` | Создание узлов логики (`SINGLETON` и `INSTANCE`) по шаблонам |
| `create_virtual_device`, `configure_driver`, `driver_control` | Создание устройств, настройка протокольных драйверов и запуск опроса |
| `list_variables`, `describe_variables`, `create_variable`, `set_variable` | Чтение и настройка переменных и правил расчёта (`@bindingRules`) |
| `configure_alert`, `configure_correlator`, `list_automation` | Настройка правил тревог (`ALERT`) и корреляторов событий (`CORRELATOR`) |
| `get_dashboard_layout`, `set_dashboard_layout`, `add_dashboard_widget` | Сборка и редактирование дашбордов (сетка `84×8`) |
| `configure_operator_ui` | Настройка рабочего места оператора (`operatorUi`) |
| `validate_bundle`, `dry_run_deploy`, `import_package` | Проверка и установка пакета `bundle.json` |

---

## 5. Подключение внешних IDE по протоколу MCP (`/api/v1/ai/mcp`)

Включив профиль `mcp`, вы можете подключить к серверу ISPF внешнюю среду разработки (например, **Cursor** или **VS Code**), чтобы внешний ИИ-помощник работал с теми же проверенными инструментами дерева объектов и читал ресурсы `contextpack://info`, `contextpack://bundle-manifest`, `contextpack://widget-types`, `contextpack://driver-catalog`.

Пример настройки `.cursor/mcp.json`:

```json
{
  "mcpServers": {
    "ispf": {
      "url": "http://localhost:8080/api/v1/ai/mcp",
      "headers": { "Authorization": "Bearer <токен-администратора>" }
    }
  }
}
```

<a id="external-agent-changes"></a>

### Как внешний агент вносит изменения

Внешний агент (без ИИ-студии в браузере) меняет дерево одним из трёх способов ниже. `ispf.mcp.allow-inband-mutate-approval` по умолчанию `false`. В `application-mcp.yml` это `ISPF_MCP_ALLOW_INBAND_MUTATE_APPROVAL`.

| Способ | Что делать |
|--------|------------|
| 1. Человек утверждает план | Утвердить план в ИИ-студии, затем вызвать `import_package` по MCP. |
| 2. Штатный REST или CLI | `POST /api/v1/applications/{id}/deploy` или `ispf deploy` под токеном администратора. Это тот же путь, что у CLI `ispf`. Этот путь проходит мимо гейта плана. Токен агента — токен администратора: вызов идёт с правами этого администратора. Скажите это явно, прежде чем отдавать токен агенту. |
| 3. Только лаборатория | `ISPF_MCP_ALLOW_INBAND_MUTATE_APPROVAL=true`. Тогда `mcp_approve_mutate_plan` открывает изменения внутри MCP. На боевых серверах не включать. |

Текст ошибки MCP уже называет ИИ-студию. Поле `hint` указывает на этот раздел.

Подробная инструкция по совместной разработке серверной модели и внешнего React-интерфейса (`ui-pack`) в Cursor приведена в документе **[Разработка собственного веб-приложения во внешней IDE](external-ide.md)**.

---

## 6. Настройка подключения к языковой модели (`application.yml`)

```yaml
ispf:
  ai:
    enabled: true
    provider: openai-compatible   # по умолчанию noop; noop | openai-compatible | ollama | custom-url
    base-url: http://llm.local:8000/v1   # по умолчанию пусто; здесь — свой сервер vLLM в сети предприятия
    model: Qwen/Qwen2.5-14B-Instruct     # по умолчанию пусто; имя модели на этом сервере
    api-key-env: OPENAI_API_KEY   # имя переменной окружения с ключом, если api-key не задан
    timeout-seconds: 600
    agent-max-steps: 256
    agent-max-tokens: 16384
    max-tokens: 65536
    temperature: 0.2
    agent-require-approval-for-mutate: true   # на боевых серверах требует подтверждения плана человеком перед изменением объектов
```

- При `agent-require-approval-for-mutate: true` (по умолчанию в промышленном профиле) любые изменяющие действия (`create_object`, `import_package` и др.) приостанавливаются до нажатия кнопки **«Утвердить план»** в интерфейсе, а факт одобрения фиксируется в журнале аудита.
- Ключ API считывается из переменной окружения, указанной в `api-key-env`, и никогда не сохраняется в базе данных или логах.
- Встроенной модели и адреса «по умолчанию» нет: пока `base-url` пуст, агент сообщает, что провайдер не настроен, а BPMN-задача `LLM_COMPLETE` завершается ошибкой `LLM base URL is not configured` (при пустой модели — `LLM model is not configured`). Для YandexGPT и GigaChat отдельного адаптера нет; подключайте их только через OpenAI-совместимую точку доступа или шлюз, который вы проверили сами.

---

## 7. Работа в веб-консоли: ИИ-студия и быстрый помощник

![ИИ-студия в веб-консоли](../assets/ispf-ai-studio.png)

В консоли администратора доступны два режима работы с ИИ:
1. **Вкладка «ИИ-студия» (`AI Studio`)** — полнофункциональное рабочее место для многошаговых задач: чат с пошаговым агентом дерева объектов, генератор пакетов `bundle.json`, просмотр трассировок и настройка провайдера.
2. **Плавающая кнопка помощника (`Copilot`)** в правом нижнем углу — контекстный консультант по текущему открытому объекту или редактируемой формуле CEL (работает в режиме чтения по текущему фокусу экрана).
