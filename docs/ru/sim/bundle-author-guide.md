> **Язык:** Русское издание. Канонический английский: [en/sim/bundle-author-guide.md](../../en/sim/bundle-author-guide.md).

# ISPF Sim — руководство автора бандла

Решения на ядре ISPF поставляются как **стандартные application bundles** (`bundle.json`). Отраслевая логика — в данных, не как Java внутри `ispf-server` ([ADR-0001](../decisions/0001-app-platform-boundary.md)).

## Секция бандла `simModels[]`

Каждая запись создаёт/обновляет `SIM_MODEL` и документ `modelJson`:

```json
{
  "simModels": [
    {
      "name": "yard-plan",
      "displayName": "План двора",
      "parentPath": "root.platform.sim-models",
      "document": {
        "format": "sim-model-v1",
        "id": "yard-plan",
        "version": "1.0.0",
        "time": { "unit": "min", "horizon": "8h" },
        "parameters": { "craneCount": 4 },
        "resources": [{ "id": "cranes", "capacity": "param.craneCount" }],
        "flow": [ /* … */ ],
        "outputs": { "kpi": ["departures", "avgWait"] },
        "bindings": [
          {
            "toParam": "craneCount",
            "from": "root.apps.yard.hub/craneCount/value"
          }
        ],
        "population": [
          {
            "resourceId": "cranes",
            "from": {
              "sourcePathPattern": "root.apps.yard.units.*",
              "objectTypes": ["CUSTOM"],
              "templateId": "yard-crane-v1"
            }
          }
        ],
        "writeBack": {
          "enabled": false,
          "maxWritesPerRun": 32,
          "targets": []
        }
      }
    }
  ]
}
```

- `parentPath` по умолчанию `root.platform.sim-models`.
- Неизвестные корневые поля документа — **ошибки** (схема + ADR-0083).
- Перед деплоем валидируйте бандл; сохранение в консоли раскрывает макросы и затем валидирует.

## Объекты двойника в том же бандле

| Роль | Тип | Заметки |
|------|-----|---------|
| Хаб решения / sim | `SINGLETON` | Оркестрация, BFF-функция `sim_run` |
| Двойник на юнит | `CUSTOM` из `INSTANCE` | Логика двойника / опционально MIXIN `sim-forecast-v1` |
| Телеметрия | дочерние `DEVICE` | Только драйверы — не хост population и не цель write-back |

В `population.from.objectTypes` указывайте хосты двойников (`CUSTOM`, …), не `DEVICE`. Опциональный `templateId` фильтрует INSTANCE/blueprint.

## Запуск прогонов из решения

- REST: `POST /api/v1/sim/experiments` с `modelPath` (async job).
- BFF: invoke функции хаба `sim_run` / `simRun` с `{ "modelPath": "…" }` (`async=false` отвергается).
- Jobs выполняются от имени владельца модели через `callForOwnerPath`.

## Opt-in write-back прогноза

Включите `writeBack.enabled=true` и перечислите цели CUSTOM (или SIM_MODEL). На двойники навесьте MIXIN `sim-forecast-v1`. Mixin write-back всегда обновляет `simForecastValue` (пишет `0`, если выбранный KPI прогноза отсутствует или не конечен), чтобы прогноз прошлого прогона не оставался рядом с новым `runId` — то же правило, что у зеркала на хабе. Зеркала на самом SIM_MODEL пишутся **всегда**, независимо от `writeBack`.

## Примеры

| Путь | Назначение |
|------|------------|
| `examples/nmtp-sim/` | SYNTHETIC модель НМТП + документы |
| `examples/nmtp-sim/object-tree-fleet/` | флот ~300 INSTANCE/CUSTOM для population |
| `examples/sim-libraries/` | макросы Э4 / lab-фикстура marketplace |

Метки честности SYNTHETIC: храните provenance рядом с примером; не заявляйте клиентские данные.

## Связанное

- Схема: `packages/ispf-plugin-sim/src/main/resources/schema/sim-model-v1.schema.json`
- [Интеграция с платформой](platform-integration.md) · [Справочник API](api-reference.md) · ADR [0083](../decisions/0083-sim-model-v1-format.md)
- Общие бандлы: [Руководство разработчика решений](../solution-developer-guide.md)
