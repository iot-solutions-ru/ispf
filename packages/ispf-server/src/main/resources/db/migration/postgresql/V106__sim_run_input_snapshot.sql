-- Persist resolved live-state / bindings snapshot per sim run (reproducibility).

ALTER TABLE sim_runs
    ADD COLUMN IF NOT EXISTS input_snapshot_json TEXT;
