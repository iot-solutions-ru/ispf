### Fixed

- ISPF Sim twin hardening from #1060 review: population empty-match keeps capacity + warns and sums multi-specs; job-path ACL uses SYSTEM vs MEMBER (`VariableAclRequestContext`); `/twin/map` snapshot requires `import:true` with per-path tenant/write checks and no DEVICE; hub mirrors cancel/fail consistently; post-run side-effect failures no longer flip COMPLETED→FAILED.
