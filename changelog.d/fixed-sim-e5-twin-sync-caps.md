### Fixed

- E5 twin rolling-horizon sync caps (max 48 windows / 1440 min per window / 10080 min total; over → 400), settable cancel `AtomicBoolean` on `SimTwinService.runRollingHorizon(body, cancel)`, and agent `modelPath` canonicalization via tenant virtual roots before ACL/compile.
