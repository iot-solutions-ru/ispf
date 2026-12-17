### Fixed

- ISPF Sim: `POST /api/v1/sim/models/validate` and model save expand `SimBlockProvider` macros before structural validation, so `Lib*` authoring documents (e.g. `nmtp-on-libraries`) no longer fail with `UNKNOWN_BLOCK`. The stored `modelJson` remains the unexpanded authoring document.
