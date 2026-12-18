# predictive-ui (ISPF Marketplace ui-pack)

Hosted React SPA for `appId=predictive` (ADR-0054).

| File | Role |
|------|------|
| `ui-pack.json` | Pack manifest |
| `../marketplace-catalog/predictive-ui/predictive-ui-1.2.1.zip` | Static SPA (index.html + assets); single tracked copy |
| `listing.manifest.json` | Marketplace listing |

## Install

```bash
# after application predictive is registered
curl -X POST -H "Authorization: Bearer $TOKEN" \
  "$ISPF/api/v1/marketplace/ui-packs/predictive-ui/install"
```

Open `https://<ispf-host>/apps/predictive/`.

Version 1.2.1 keeps lighting and type on the same origin: procedural environment lighting for the 3D scene, and system fonts. The page is built for the `/apps/` Content-Security-Policy (`connect-src 'self'`, `style-src 'self' 'unsafe-inline'`).
