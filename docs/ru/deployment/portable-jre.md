# Портативный архив со встроенной JRE 25

> **Статус:** путь упаковки для одного ПК / air-gap. Дополнение к обычному [portable zip](../getting-started.md), которому нужен JDK на хосте.

## Артефакты

| Архив | Нужен JDK на хосте? | Учётки по умолчанию |
|-------|---------------------|---------------------|
| `ispf-*-portable.zip` | **Да** — JDK 25 в `PATH` | `admin` / `admin` (локальное демо) |
| `ispf-*-portable-jre.zip` | **Нет** — jlink JRE 25 внутри | **Нет** пароля по умолчанию — first-run setup |

Классический portable zip **не меняется**. Вариант с JRE — **отдельный** артефакт: `scripts/package-portable-jre.sh`.

## Сборка

Нужны `ispf-server.jar` с `-PembedWebConsole=true`, каталог `drivers/` (или `build/driver-packs`) и **JDK 25** с `jlink` (`ISPF_JLINK_JAVA_HOME` или кэш Foojay `~/.gradle/jdks`).

```bash
./scripts/package-portable-jre.sh --version 0.0.0 --jar path/to/ispf-server.jar --out-dir .
```

**Честно про загрузки:** если среда не может скачать JDK 25, укажите уже установленный Temurin 25. Дерево jlink **привязано к ОС** (Linux ≠ Windows).

## Первый запуск (ужесточённый H2)

`start-jre.*` поднимает `--spring.profiles.active=local,portable-hardened`: нет `admin`/`admin`; `POST /api/v1/auth/setup` задаёт пароль администратора (≥ 8 символов).

## Проверка `sim_run`

`PlatformJobWorkerScheduler` находит бины `PlatformJobExecutor`; `SimRunJobExecutor` обслуживает тип `sim_run`. После setup: `POST /api/v1/sim/experiments` с `async: true` и опрос `GET /api/v1/sim/runs/{runId}`.

## РЕД ОС

РЕД ОС указан как **целевая** платформа для этого single-PC архива. **В среде агента/CI этот путь на РЕД ОС не проверялся** — перед продом прогоните `start-jre.sh` на хосте РЕД ОС (arch/glibc, `/api/v1/info`, setup, пробный `sim_run`).
