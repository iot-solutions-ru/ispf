# ISPF Sim Э3 — статус сервиса экспериментов (честно)

Э3 опирается на **собственное DES-ядро** (Э1/Э2). Без JaamSim. Логика экспериментов в `ispf-plugin-sim`; сервер — только `.../sim/`.

## Реализовано в этом фундаменте

| Область | Что вошло |
|---------|-----------|
| **Библиотека** | `com.ispf.plugin.sim.experiment.*`: `ExperimentSpec` (факторы, `SeedPolicy` INDEPENDENT\|CRN, `StopRule` FIXED\|CI_HALFWIDTH), `ExperimentRunner` (Монте-Карло, OFAT-чувствительность, CRN-парное сравнение), средние KPI + полуширина 95% CI, заглушки `OptimizerApi` / `CalibrationApi`. |
| **Тесты** | CRN-семена, останов по CI vs фиксированный максимум, таблица OFAT, парная разность CRN. |
| **REST (async)** | `POST /api/v1/sim/experiments/monte-carlo`, `POST .../sensitivity`, `GET .../experiments/{id}` — ACL через `ObjectAccessService`; задания `sim_experiment` в `platform_jobs`. |
| **Одиночный прогон Э1** | `POST /api/v1/sim/experiments` без изменений. |
| **Заглушки** | optimizer/calibration — JSON со статусом `STUB`. |

## Не заявлено / не сделано

| Критерий | Честность |
|----------|-----------|
| **32 ядра, SSP ≤ 1 ч** | **Не заявлено.** Репликации в MVP **последовательно** в одном JVM на задание. |
| **Оптимизация / калибровка** | Только **заглушки API**. |
| **Параллельный fan-out** | Эскиз в `ParallelExperimentFanOut`; дробление на дочерние jobs **не** доведено до прод-уровня. |
| **ForkJoin в runner** | По умолчанию выключен. |
| **UI консоли** | Мастера экспериментов нет. |
| **CRN между узлами** | Детерминизм в процессе; кластерная гарантия не доказана. |

## См. также

- `docs/en/sim/e3-status.md` (пример кода на Java)
- Э1/Э2 status docs, ADR 0031 (platform jobs)