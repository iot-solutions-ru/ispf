# ContextPack (FW-41 / BL-182)

Versioned AI context for bundle generation. Built from docs and `examples/*/bundle.json`.

```bash
python tools/ai-pack/build.py --check
```

`bootRun` writes a fresh pack to `build/generated/ai/context-pack.json` and does not modify the committed copies. Pull requests must not commit them. The Context pack workflow updates both copies when started with `workflow_dispatch` (not when a release tag is pushed; the release JAR is built from the tag by Gradle). An IDE run that does not delegate the build to Gradle reads `packages/ispf-ai-agent/src/main/resources/ai/context-pack.json`, which can be older than the branch until that workflow updates `main`. If `main` rejects `GITHUB_TOKEN`, set the repository secret `CONTEXT_PACK_TOKEN` to a PAT or GitHub App token that can push. The workflow fails with instructions rather than opening a pull request with `GITHUB_TOKEN`, because that pull request would not run CI. With the secret, a push that is still rejected opens `automation/context-pack`, and that pull request does run CI.

Committed copies (identical):

- `ai/context/generated/ispf-context-pack.json`
- `packages/ispf-ai-agent/src/main/resources/ai/context-pack.json` (classpath snapshot for AI agent / server)

Includes **`competitiveGapIndex`** (readiness gaps from `docs/en/competitive-scorecard.md`). At runtime the server adds a **live overlay** (`livePlatform` on `GET /api/v1/ai/tools/context-pack`) — drivers, apps, object counts — refreshed via cache epoch / `POST .../context-pack/refresh`. Search: `search_context topic=gaps`.
