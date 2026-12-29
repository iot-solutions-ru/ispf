# Contributing to ISPF

## License

By contributing to this repository, you agree that your contributions are licensed under
the same terms as the project (**GNU AGPL v3**), and you grant the copyright holder the
rights described in [CLA.md](CLA.md) (dual licensing / commercial relicensing).

## Before a pull request

1. Sign or accept [CLA.md](CLA.md) (Contributor License Agreement).
2. Do not commit industry-specific Java, customer bundles, or secrets.
3. Do not commit local scratch (`tmp*`, `*.log`, `packages.zip`, `web-console-hotfix.zip`, `apps/web-console/tmp-bpmn-*`).
   Do not commit binaries or build outputs: CI runs `node tools/repo-hygiene/check-tracked-binaries.mjs`
   (binary extensions must be allow-listed there, files > 2 MiB need a reason, ui-pack zips live only under
   `examples/marketplace-catalog/` within a 20 MiB budget). Publish anything else as a CI/Release artifact.
4. See [docs/en/plugins.md](docs/en/plugins.md) and [docs/en/license.md](docs/en/license.md) for boundaries.
5. For a user-visible platform change, add a changelog fragment instead of editing
   [CHANGELOG.md](CHANGELOG.md) or [docs/ru/changelog.md](docs/ru/changelog.md).
   Use the same file name in both directories:

   - `changelog.d/<name>.md` — English, one `### Added` / `Changed` / `Deprecated` /
     `Removed` / `Fixed` / `Security` section and `- ` bullets
   - `docs/ru/changelog.d/<name>.md` — Russian (`### Добавлено` / `Изменено` /
     `Устарело` / `Удалено` / `Исправлено` / `Безопасность`)

   Before tagging a release, assemble the fragments and commit the result (the
   release workflow rejects a tag while fragments are still present):

   ```bash
   python tools/changelog/assemble.py --version 1.2.3
   ```

   That moves the fragments and everything already under `[Unreleased]` into
   `## [version] - date`, and leaves `[Unreleased]` empty. Tag that commit.

   `.gitattributes` sets `merge=union` on the two changelog files for **local**
   `git merge` and `git rebase` only. GitHub's merge button and conflict check
   do not use merge drivers from `.gitattributes`, so a conflict still shows in
   the GitHub UI. Union keeps both sides' added lines, in no guaranteed order,
   and does not remove duplicates. Read the file after a local merge.

   Russian guide: [docs/ru/contributing.md](docs/ru/contributing.md).
6. A variable that create or update would reject or normalize must be registered as an
   `ObjectVariableConstraint` (`applies` for the object type and variable name,
   `validateAndNormalize` returning the stored value or throwing `IllegalArgumentException`).
   `ObjectVariableService` runs the registry for direct writes, system writes, and runtime
   writes, which covers REST, agent tools, scripts, and bundle upserts. Reuse the create/update
   parser so the error text and the stored value match. Do not add a controller-only check.
   A member that is not a variable (invoke roles on functions, events, and blueprint members)
   must call the same helper from every upsert path.
7. Do not commit the AI context pack. `ai/context/generated/ispf-context-pack.json`
   and `packages/ispf-ai-agent/src/main/resources/ai/context-pack.json` are the same
   generated document. `bootRun` and tests build a fresh pack into `build/generated/`
   and do not modify those files. An IDE launch that does not delegate to Gradle
   reads the committed file, which can be older than the branch. The Context pack
   workflow (`.github/workflows/context-pack.yml`) regenerates both copies when
   started with `workflow_dispatch`. It does not run on a release tag; Gradle
   builds that tag's pack into the JAR. If `main` rejects `GITHUB_TOKEN`, set
   the repository secret `CONTEXT_PACK_TOKEN` to a PAT or GitHub App token that
   can push (and open a pull request if push is still denied). The workflow does
   not open a pull request with `GITHUB_TOKEN`: that pull request would not run
   CI. Pull-request CI runs `python tools/ai-pack/build.py --check` and a full
   build to a temporary file; it does not require the committed pack to be
   current.

## Driver changes

Each device driver lives in `packages/ispf-driver-*` and ships as a **driver pack** (see
[docs/en/licensed-driver-packs.md](docs/en/licensed-driver-packs.md)). After changing a driver:

```powershell
.\gradlew :packages:ispf-driver-<name>:assembleDriverPack
```

Regenerate catalog if you add a new driver module:

```powershell
python tools/generate-driver-packs-json.py
```

Protocol **STUB** catalog (one pack per `driverId`, Apache-2.0):

```powershell
python tools/driver-stubs/generate-protocol-stubs.py
python tools/generate-driver-packs-json.py
```

Edit `tools/driver-stubs/protocol-stubs.yaml`, then regenerate. Stubs stay `DriverMaturity.STUB` until promoted. Shared base: `packages/ispf-driver-stub-kit` (not a pack).

Refresh driver catalog tables in docs:

```powershell
python tools/driver-stubs/generate-driver-catalog-docs.py
```


## Tests

**Python 3 must be on `PATH` for backend tests:** `ContextPackContractParityTest` runs `tools/ai-pack/build.py` and `tools/driver-stubs/generate-driver-catalog-docs.py` (override the interpreter with the `PYTHON` environment variable). On failure the test prints the script's combined stdout/stderr.

**Recommended pre-push** (matches [CI pr-fast](.github/workflows/ci.yml)):

```powershell
.\tools\ci\pr-fast.ps1
```

Backend only:

```powershell
.\gradlew testPrFast `
  -Dispf.test.skipLoad=true -Dispf.test.skipFederation=true -Dispf.driver.packs=dev
.\gradlew coverageVerify   # JaCoCo floors (coverageFloors in build.gradle.kts) — CI fails below them
```

Nightly backend slice (load + federation gates):

```powershell
.\tools\ci\nightly.ps1
```

Targeted example (no driver packs):

```powershell
.\gradlew :packages:ispf-core:test --tests com.ispf.core.model.DataRecordTest
```

Full server regression (all driver packs, load tests):

```powershell
.\gradlew syncAllDriverPacks :packages:ispf-server:test -Dispf.driver.packs=all
```

See [docs/en/getting-started.md](docs/en/getting-started.md) § Fast local dev & QA.
