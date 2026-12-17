### Changed

- ISPF Sim twin live-state is tree-native only: `/twin/map` and `/twin/rolling-horizon` require `modelPath` and resolve via bindings/`SimObjectAccess`; optional object-tree snapshots are thin imports into tree variables (table snapshots rejected). Run KPIs/status always mirror onto SIM_MODEL hub variables; sim services use `SimObjectAccess` instead of direct `ObjectManager`.
