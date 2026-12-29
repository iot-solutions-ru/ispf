> **Язык:** Русское издание. Канонический английский: [en/sim/crosscheck-simpy-salabim.md](../../en/sim/crosscheck-simpy-salabim.md).

# Кросс-проверка DES SimPy / Salabim

> **Статус:** Только тестовая сторона. Хаб: [validation-plan.md](validation-plan.md).

Python SimPy и Salabim **не** являются runtime-зависимостями ISPF. Они ставятся в
**`pr-fast` и ночной сборке CI** (`pip install simpy==4.1.2 salabim==26.0.9 greenlet==3.5.6`) и требуются там через
`ISPF_DES_CROSSCHECK=1` на backend job. Локально без флага и без пакетов DES-утверждения
пропускаются (`Assumptions.assumeTrue(false)`).

## Скрипты

| Скрипт | Роль |
|--------|------|
| `packages/ispf-plugin-sim/src/test/resources/reference/mm1_simpy_reference.py` | Аналитический smoke; опционально `--des` / `--simpy` |
| `packages/ispf-plugin-sim/src/test/resources/reference/mm1_salabim_reference.py` | Аналитический smoke; опционально `--des` / `--salabim` |
| `packages/ispf-plugin-sim/src/test/resources/reference/des_models_simpy.py` | Пять моделей §5 + M/M/1 (`--model … --des`) |
| `packages/ispf-plugin-sim/src/test/resources/reference/des_models_salabim.py` | Те же модели (нужен `greenlet`) |
| `tools/sim-crosscheck/mm1_simpy.py` | Хелпер workspace (те же флаги) |

По умолчанию (без флагов) печатаются аналитические KPI:

```bash
python3 packages/ispf-plugin-sim/src/test/resources/reference/mm1_simpy_reference.py
# → {"source":"analytical","W":2.0,...}
```

## Локальный DES

```bash
pip install --user simpy==4.1.2 salabim==26.0.9 greenlet==3.5.6
export ISPF_DES_CROSSCHECK=1
./gradlew :packages:ispf-plugin-sim:test --tests com.ispf.plugin.sim.engine.DesCrossCheckTest
```

## Java-гейт

`DesCrossCheckTest` (**валидация** — независимые ГСЧ):

1. Всегда запускает аналитический smoke (замкнутая форма M/M/1).
2. При `ISPF_DES_CROSSCHECK=1` (CI): отсутствие SimPy/Salabim **валит** сборку.
3. Без флага (локальный default): отсутствие пакетов **пропускает** DES-утверждения.
4. Когда DES доступен: пять моделей §5 плюс M/M/1 против SimPy и Salabim. ISPF — потоки LXM;
   Python — свой ГСЧ. Индексы репликаций — **разные salted seeds**. Гейты: пересекающиеся
   95% t-CI среднего пребывания по 8 сидам, Welch \(p > 0.05\), KS пребывания \(D \le 0.15\).

`DesImplementationEquivalenceTest` — **не** кросс-engine валидация: тот же сид внутри ISPF
должен воспроизвести `resultsHash`. Побитовый CRN ISPF↔Python не реализован и не заявлен.

## JaamSim (opt-in, не CI)

Те же пять моделей через `JaamSimDesCrossCheckTest` при `ISPF_JAAMSIM_DES=1`.
Не зависимость платформы. JDK 25 пишет пустой `.rep` — для subprocess используйте JDK 17–21.
См. `packages/ispf-plugin-sim/src/test/resources/reference/README.md`.

## Честность воспроизводимости

Равенство hash при том же сиде ×3 гейтится на **одном хосте** (`GoldenPassportTest` + фикстура).
Побитовая воспроизводимость на **двух хостах** в этом репозитории **не доказана**
(артефакт `build/test-results/sim-golden-passport.txt` — для сравнения на втором хосте).
