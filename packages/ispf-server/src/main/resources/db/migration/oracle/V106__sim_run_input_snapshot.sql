-- Persist resolved live-state / bindings snapshot per sim run (reproducibility).

DECLARE
  col_count NUMBER;
BEGIN
  SELECT COUNT(*) INTO col_count FROM user_tab_columns
   WHERE table_name = 'SIM_RUNS' AND column_name = 'INPUT_SNAPSHOT_JSON';
  IF col_count = 0 THEN
    EXECUTE IMMEDIATE 'ALTER TABLE sim_runs ADD input_snapshot_json CLOB';
  END IF;
END;
/
