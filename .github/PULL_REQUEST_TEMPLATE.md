## Summary

<!-- What changed and why. -->

## Changelog

Add one fragment per user-visible change. Do not edit `CHANGELOG.md` or `docs/ru/changelog.md` in this pull request.

- [ ] `changelog.d/<name>.md`
- [ ] `docs/ru/changelog.d/<name>.md` (same file name)

A fragment is the changelog note. `python tools/changelog/assemble.py --version <version>` folds fragments into the changelog under the release heading.

## Context pack

- [ ] This pull request does not commit `ai/context/generated/ispf-context-pack.json` or `packages/ispf-ai-agent/src/main/resources/ai/context-pack.json`

Those files are regenerated on `main` by the Context pack workflow. CI still checks that the pack builds from this branch.

Кратко: фрагмент журнала в `changelog.d/` и `docs/ru/changelog.d/`; пересобранный пакет контекста ИИ в pull request не коммитить.
