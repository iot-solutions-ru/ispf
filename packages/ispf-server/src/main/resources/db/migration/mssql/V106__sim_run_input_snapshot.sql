-- Persist resolved live-state / bindings snapshot per sim run (reproducibility).

IF COL_LENGTH('sim_runs', 'input_snapshot_json') IS NULL
BEGIN
    ALTER TABLE sim_runs ADD input_snapshot_json NVARCHAR(MAX) NULL;
END
GO
