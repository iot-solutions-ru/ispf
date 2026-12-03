# Changelog fragments

Pull requests add a fragment here instead of editing `CHANGELOG.md`.

One file per change, lowercase name, same file name as `docs/ru/changelog.d/<name>.md`:

```markdown
### Changed

- What changed, in English. Start each note with "- ".
```

Headings: `Added`, `Changed`, `Deprecated`, `Removed`, `Fixed`, `Security`.

At release, from the repository root:

```bash
python tools/changelog/assemble.py --version 1.2.3
```

That moves the fragments and everything already under `[Unreleased]` into `## [1.2.3] - <date>` in `CHANGELOG.md` and `docs/ru/changelog.md`, leaves `[Unreleased]` empty, and deletes the fragments. Commit that result and tag it. `merge=union` on the changelog files applies only to a local `git merge` or `git rebase`. GitHub's merge button does not use it. Do not commit `ai/context/generated/ispf-context-pack.json` or `packages/ispf-ai-agent/src/main/resources/ai/context-pack.json` in the same pull request.
