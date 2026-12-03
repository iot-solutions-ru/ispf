# ContextPack (FW-41 / BL-182)

Versioned AI context for bundle generation. Built from docs and `examples/*/bundle.json`.

```bash
python tools/ai-pack/build.py --check
```

`bootRun` writes a fresh pack to `build/generated/ai/context-pack.json` and does not modify the committed copies. Pull requests must not commit them. The Context pack workflow updates both copies on `main`.

Committed copies (identical):

- `ai/context/generated/ispf-context-pack.json`
- `packages/ispf-ai-agent/src/main/resources/ai/context-pack.json` (classpath snapshot for AI agent / server)

Includes **`competitiveGapIndex`** (readiness gaps from `docs/en/competitive-scorecard.md`). At runtime the server adds a **live overlay** (`livePlatform` on `GET /api/v1/ai/tools/context-pack`) — drivers, apps, object counts — refreshed via cache epoch / `POST .../context-pack/refresh`. Search: `search_context topic=gaps`.
