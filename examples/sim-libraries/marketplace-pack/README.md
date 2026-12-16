# Marketplace pack (E4 — all six templates inlined)

`bundle.json` + `listing.manifest.json` are generated / kept in sync by:

```bash
python3 tools/sim-libraries/package_marketplace_bundle.py
# or
./gradlew packageSimLibraryMarketplaceBundle
```

The packager also syncs
[`../local-catalog/ispf-sim-library-templates/`](../local-catalog/ispf-sim-library-templates/)
so a **local / file catalog** can install the same artifact. `--check` /
`checkSimLibraryMarketplaceBundle` fails if either copy is stale.

## Install path

| Path | Status |
|------|--------|
| Local marketplace (`GET/POST /api/v1/marketplace/bundles/...`) | **Wired** via [`../local-catalog/`](../local-catalog/) — set `ISPF_MARKETPLACE_LOCAL_DIR` to that folder |
| Bundle deploy (`POST /api/v1/applications/.../deploy` or `ispf deploy`) | Supported (`simModels[]`) |
| Remote marketplace one-click (`POST .../marketplaces/.../listings/.../install`) | Listing slug reserved (`ispf-sim-library-templates`); **publish to a live host needs human credentials** — use the local fixture until then |

### Local one-click (lab)

```bash
export ISPF_MARKETPLACE_LOCAL_DIR="$(pwd)/examples/sim-libraries/local-catalog"
# admin / developer token:
curl -sS -H "Authorization: Bearer $TOKEN" \
  http://localhost:8080/api/v1/marketplace/bundles
curl -sS -X POST -H "Authorization: Bearer $TOKEN" \
  http://localhost:8080/api/v1/marketplace/bundles/ispf-sim-library-templates/install
```

Harness test: `SimLibraryMarketplaceLocalInstallTest`.

### Console

**System** → **Solutions** (page title "Solution catalog"). The **Marketplace** block talks to the configured remote host; for this pack in lab, prefer the local bundles API above or point `ISPF_MARKETPLACE_LOCAL_DIR` at `local-catalog`.

`metadata.marketplace.installPath` is `local-marketplace`. Templates remain teaching stencils — not certified domain packs.
