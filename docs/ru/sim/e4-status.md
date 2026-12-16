> **Язык:** Русское издание. Канонический английский: [en/sim/e4-status.md](../../en/sim/e4-status.md).

# ISPF Sim Э4 — отраслевые библиотеки (честно)

Э4 поставляет **шаблонные библиотеки**, SPI **`SimBlockProvider`**, **упаковщик для каталога**, который вшивает все шесть шаблонов, **локальный каталог** для lab-установки в один клик, композицию **NMTP-on-libraries (−40%)** и **скелет 3D asset pack**. Новая отраслевая логика **не** пишется на Java в `ispf-server` (макросы провайдера — в `ispf-plugin-sim`).

## Реализовано

| Область | Что вошло |
|---------|-----------|
| **Каталог шаблонов** | `rail/`, `road/`, `pto-crane/`, `warehouse-stack/`, `berth-ship/`, `pedestrian/` — README с инвентарём DES-блоков, `sim-model.json`, `symbols/`. |
| **SPI `SimBlockProvider`** | Интерфейс через `ServiceLoader` в `ispf-plugin-sim`; компилятор раскрывает неизвестные `flow[].block` до валидации. |
| **Демо-провайдер** | `DemoLibraryMacroProvider` — макросы `Lib*` + `LibNmtpExportSpine`; `compact: true` убирает учебные ветки; `seedSource: false` для цепочек. |
| **Упаковщик** | `tools/sim-libraries/package_marketplace_bundle.py` + задачи Gradle — **все шесть** шаблонов вшиты в `marketplace-pack/bundle.json` + `listing.manifest.json` (упаковщик для каталога; развёртывание пакета — через install API / локальную фикстуру). |
| **Локальная установка** | Фикстура `examples/sim-libraries/local-catalog/` — `ISPF_MARKETPLACE_LOCAL_DIR`, затем `GET/POST /api/v1/marketplace/bundles/ispf-sim-library-templates/install`. Тест: `SimLibraryMarketplaceLocalInstallTest`. |
| **Путь в консоли** | **System → Solutions** (каталог решений). Блок Marketplace — удалённый хост; lab — локальная фикстура. |
| **CI** | Тесты шаблонов, SPI и `nmtp-on-libraries`. |
| **NMTP-on-libraries** | `LibNmtpExportSpine` + compact road + berth; **измерено после раскрытия = 23** (≤ 0.6 × 42 = 25; доля **0.548**, −45.2%). Сравнение **только по числу блоков потока**, не по KPI (`compact` убирает учебные ветки). |
| **Скелет 3D-пакета** | `examples/sim-libraries/asset-pack-3d/` — `pack.manifest.json` + `models/cube.gltf`; опциональный `SimViewer3D.loadGltf` (`certified: false`). |

## Не заявлено / не сделано

| Тема | Честность |
|------|-----------|
| **Сертифицированные пакеты** | Шаблоны — **учебные заготовки**, не проверенные инженерные библиотеки. |
| **Публикация на удалённый marketplace** | Slug `ispf-sim-library-templates` зарезервирован; **публикация на живой хост требует человеческих учётных данных**. Локальный/файловый каталог доказывает путь install API. |
| **Символы** | SVG — заглушки, не единый стандарт мнемосхем. |
| **Полная пересборка NMTP** | Крупная модель остаётся в `examples/nmtp-sim/sim-model.json` (42 блока). Композиция **не** заявляет паритет KPI/истории. |
| **NMTP INSTANCE fleet** | `examples/nmtp-sim/object-tree-fleet/` — ~300 SYNTHETIC CUSTOM-двойников (20+ шаблонов + персонал), модель на `population`. Не полевые данные. |
| **Сертифицированные 3D-пакеты** | Куб glTF — только smoke для загрузчика, не заводская графика. |
| **UI консоли** | Нет мастера «выбрать отраслевой шаблон». |
| **JaamSim** | Вне объёма работ Э4 по библиотекам. |

## См. также

- `docs/en/sim/e4-status.md`
- Э3: `docs/ru/sim/e3-status.md`
- Локальный каталог: `examples/sim-libraries/local-catalog/`
- 3D-скелет: `examples/sim-libraries/asset-pack-3d/`
