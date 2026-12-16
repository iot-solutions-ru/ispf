# ISPF Sim Э2 — продуктовый статус (честно)

Э2 опирается на **собственное DES-ядро** (Э1). Без JaamSim. Без отраслевого Java в `ispf-server`.

## Работает сейчас (критерии в репозитории)

| Область | Что вошло |
|---------|-----------|
| **Flow ↔ JSON** | Round-trip `@ispf/sim-viz` даёт пустой structural diff; палитра Flow добавляет типы из `KNOWN_BLOCKS`; drag сохраняет нестроковый `next`. |
| **ABM v1 в DES** | `statecharts{}` компилируются; агенты через `statechart`; `Replication` вешает `StatechartRuntime` и шагает по `deliverMessage` / `postMessage`. |
| **Сети** | Dijkstra + occupancy; JSON Schema для `nodes`/`segments`; path cache; unit-тесты. |
| **2D Run** | MoveTo/Transporter пишут `poseTrace` и `animationFrames`; вкладка Run рисует `SimCanvas2D` (live + post-run). |
| **3D beta** | `SimViewer3D` на three.js (сферы); метка **beta**; в jsdom возможен `beta-no-webgl`. **30fps в CI не заявляется.** |
| **Интерактивный прогон** | `RunControl` на живых jobs; REST pause/resume/speed/inspect (+ GET control); ACL как у cancel; Run-вкладка бьёт в API. Live poses/inspect — не чаще ~250 мс wall-clock и только пока опрашивают `/control` (или задан inspect). |

## Пока expert / lab (не закрыто автоматически)

| Критерий | Честность |
|----------|-----------|
| **Аналитик ≤1 ч** | Экспертное сопровождение **не** закрывается автоматически. |
| **GPU 30fps (2D 2000 / 3D 500)** | Зрители есть; CI/jsdom **не** доказывают 30fps на реальном дисплее. |
| **НМТП per-wagon** | Позы — **синтетические** координаты узлов сети MoveTo, не телеметрия вагонов порта. |
| **CEL-guard в statecharts** | CEL по возможности, иначе атрибут; полноценный UX — lab. |
| **WebSocket live** | Inspect/poses через polling REST `/control`; отдельного WS ещё нет. |
| **Ускорение `paceWallClock`** | При base delay 1 мс `speed > 1` обрезает sleep до 0 — реально работает только замедление. Модельное время / KPI не меняются. |
| **Multi-node run control** | `SimRunSessionRegistry` — **in-memory на одном узле**. Запрос управления на другую реплику даёт 409, пока нет affinity. |

## Покрытие CI

| Набор | Где |
|-------|-----|
| vitest `@ispf/sim-viz` | джоба `web-console` при изменениях console / sim-viz |
| ABM + сети + bind | `:packages:ispf-plugin-sim:test` |
| ACL REST | `SimControllerAclTest` |

## См. также

- Э1: `docs/ru/sim/e1-acceptance-status.md`
- ADR: `docs/en/decisions/0082-custom-des-sim-engine.md`, `0083-sim-model-v1-format.md`
