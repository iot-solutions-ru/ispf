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

Команда переносит фрагменты и всё, что уже лежит под `[Unreleased]`, в раздел `## [1.2.3] - <дата>` в `CHANGELOG.md` и `docs/ru/changelog.md`, оставляет `[Unreleased]` пустым и удаляет фрагменты. Этот коммит и нужно помечать тегом. `merge=union` на файлах журнала действует только при локальных `git merge` и `git rebase`. Кнопка слияния GitHub его не использует. В том же pull request не коммитьте `ai/context/generated/ispf-context-pack.json` и `packages/ispf-ai-agent/src/main/resources/ai/context-pack.json`.
