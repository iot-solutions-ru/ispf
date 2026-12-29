### Fixed

- **SQL binding upsert** — create and update check `targetObjectPath` against the variable name being saved, and leave the live `variable` name unchanged until that name is stored. A concurrent direct `targetObjectPath` write therefore uses the name already on the binding. If the target write fails before the new path is applied, the stored variable name stays as it was. If the target write fails after the new path is already in memory (`persistVariable`, audit, or event publishing), the binding keeps the new variable name so it still matches that target.
