### Added

- SYNTHETIC флот NMTP (~300 INSTANCE-двойников, 28 моделей, роли персонала) в `examples/nmtp-sim/object-tree-fleet/`, привязка через корневой `population[]` (Object Query `from` + `templateId`); `param.*` остаётся запасным capacity для CI.
- Отдельный путь упаковки `ispf-*-portable-jre.zip` (`scripts/package-portable-jre.sh`, jlink JRE 25) с профилем `portable-hardened`: без `admin`/`admin`, first-run `POST /api/v1/auth/setup`.
