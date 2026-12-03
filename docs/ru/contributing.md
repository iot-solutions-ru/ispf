# Участие в разработке ISPF

> Английский оригинал: [CONTRIBUTING.md](../../CONTRIBUTING.md).

Лицензия вклада — **GNU AGPL v3**, права на двойное лицензирование описаны в [CLA.md](../../CLA.md). Не коммитьте отраслевой Java-код заказчика, чужие пакеты решений и секреты. Границы: [plugins.md](plugins.md), [license.md](license.md).

## Журнал изменений

Для заметного изменения платформы добавьте **фрагмент**, а не строку в `CHANGELOG.md` или [changelog.md](changelog.md).

Одинаковое имя файла в обоих каталогах:

- `changelog.d/<имя>.md` — английский (`### Added`, `Changed`, `Deprecated`, `Removed`, `Fixed`, `Security`)
- `docs/ru/changelog.d/<имя>.md` — русский (`### Добавлено`, `Изменено`, `Устарело`, `Удалено`, `Исправлено`, `Безопасность`)

Каждая заметка начинается с `- `.

Перед тегом релиза соберите фрагменты под заголовок версии и закоммитьте результат. Workflow релиза отклоняет тег, пока фрагменты ещё лежат в каталогах:

```bash
python tools/changelog/assemble.py --version 1.2.3
```

## Пакет контекста ИИ

Не коммитьте пересобранный пакет. Это один и тот же документ в двух путях:

- `ai/context/generated/ispf-context-pack.json`
- `packages/ispf-ai-agent/src/main/resources/ai/context-pack.json`

`bootRun` и тесты пишут свежий пакет в `build/generated/` и эти файлы не меняют. Workflow Context pack (`.github/workflows/context-pack.yml`) обновляет обе копии на `main` и при теге `v*`. В CI pull request пакет собирается из исходников ветки (`python tools/ai-pack/build.py --check`); актуальность закоммиченных копий не требуется.

Проверки и драйверы — в [CONTRIBUTING.md](../../CONTRIBUTING.md).
