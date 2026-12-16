### Added

- NMTP SYNTHETIC INSTANCE fleet (~300 units, 28 models, personnel roles) under `examples/nmtp-sim/object-tree-fleet/`, bound via root `population[]` (Object Query `from` + `templateId`); `param.*` capacity remains CI fallback.
- Separate `ispf-*-portable-jre.zip` packaging path (`scripts/package-portable-jre.sh`, bundled jlink JRE 25) with `portable-hardened` profile: no default `admin`/`admin`, first-run `POST /api/v1/auth/setup`.
