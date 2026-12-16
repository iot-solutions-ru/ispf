# Local catalog fixture (sim libraries)

Dev/lab fixture that proves the **marketplace install path** for
[`../marketplace-pack/`](../marketplace-pack/) without publishing to a remote host.

## What it is

| Path | Role |
|------|------|
| `ispf-sim-library-templates/listing.manifest.json` | Free listing (`slug=ispf-sim-library-templates`) |
| `ispf-sim-library-templates/bundle.json` | Same artifact as `marketplace-pack/bundle.json` (kept in sync by the packager) |

Point the platform local marketplace root at this folder:

```bash
export ISPF_MARKETPLACE_LOCAL_DIR="$(pwd)/examples/sim-libraries/local-catalog"
# or Spring: ispf.marketplace.local-bundles-dir=...
```

## Install APIs (local / file catalog)

With an `admin` or `developer` token:

```http
GET  /api/v1/marketplace/bundles
POST /api/v1/marketplace/bundles/ispf-sim-library-templates/install
```

`GET` must show `validationStatus: OK` for the slug. `POST` deploys `simModels[]` via the same bundle deploy pipeline as other free local listings.

## Console path

1. Sign in to the Web Console (`http://localhost:5173` in a source run).
2. Open **System** → tab **Solutions** (page title: "Solution catalog").
3. For **remote** catalogs, use the **Marketplace** block (default host `https://marketplace.ispf.ai`).
4. For this **local** fixture, use the local bundles API above, or set `ISPF_MARKETPLACE_LOCAL_DIR` so lab tooling lists the pack. Remote one-click publish of this pack still needs human marketplace credentials — this fixture is the proof harness until then.

## Harness

```bash
# regenerate + sync local-catalog copy of bundle.json
python3 tools/sim-libraries/package_marketplace_bundle.py

# unit proof (mocked deploy): lists + install against this fixture root
./gradlew :packages:ispf-server:test --tests '*SimLibraryMarketplaceLocal*'
```

## Honesty

- Remote marketplace listing publish is **not** claimed here.
- Templates remain teaching stencils, not certified industry packs.
- Direct `POST /api/v1/applications/.../deploy` still obeys signed-license rules when that check is on; the local marketplace free-install path is the trusted lab shortcut (same as other `examples/marketplace-catalog` listings).
