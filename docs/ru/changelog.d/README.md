# Фрагменты журнала изменений

Pull request добавляет фрагмент сюда, а не строку в `docs/ru/changelog.md`.

Один файл на изменение, имя в нижнем регистре, то же имя, что у `changelog.d/<имя>.md`:

```markdown
### Изменено

- Что изменилось, по-русски. Каждая заметка начинается с «- ».
```

Заголовки: `Добавлено`, `Изменено`, `Устарело`, `Удалено`, `Исправлено`, `Безопасность` (английские `Added`, `Changed`, `Deprecated`, `Removed`, `Fixed`, `Security` тоже принимаются).

Перед тегом релиза из корня репозитория:

```bash
python tools/changelog/assemble.py --version 1.2.3
```

Команда вставляет раздел `## [1.2.3] - <дата>` после `[Unreleased]` в `CHANGELOG.md` и `docs/ru/changelog.md` и удаляет фрагменты. Этот коммит и нужно помечать тегом. В том же pull request не коммитьте `ai/context/generated/ispf-context-pack.json` и `packages/ispf-ai-agent/src/main/resources/ai/context-pack.json`.
