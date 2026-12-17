-- Persist resolved live-state / bindings snapshot per sim run (reproducibility).

ALTER TABLE sim_runs
    ADD COLUMN input_snapshot_json LONGTEXT NULL;
