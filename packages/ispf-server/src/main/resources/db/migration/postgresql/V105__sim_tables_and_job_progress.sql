-- ISPF Sim Э1: experiment/run metadata + job progress/cancel support
-- Separate ALTER statements for H2 (PostgreSQL MODE) compatibility.

ALTER TABLE platform_jobs
    ADD COLUMN IF NOT EXISTS progress_pct DOUBLE PRECISION;

ALTER TABLE platform_jobs
    ADD COLUMN IF NOT EXISTS progress_message VARCHAR(512);

ALTER TABLE platform_jobs
    ADD COLUMN IF NOT EXISTS cancel_requested BOOLEAN NOT NULL DEFAULT FALSE;

CREATE TABLE IF NOT EXISTS sim_experiments (
    experiment_id   UUID PRIMARY KEY,
    model_path      VARCHAR(512) NOT NULL,
    name            VARCHAR(256) NOT NULL,
    status          VARCHAR(32)  NOT NULL,
    plan_json       TEXT,
    created_at      TIMESTAMP    NOT NULL,
    created_by      VARCHAR(128),
    updated_at      TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_sim_experiments_model_path ON sim_experiments (model_path);

CREATE TABLE IF NOT EXISTS sim_runs (
    run_id          UUID PRIMARY KEY,
    experiment_id   UUID,
    job_id          UUID,
    model_path      VARCHAR(512) NOT NULL,
    model_sha256    VARCHAR(64),
    master_seed     BIGINT       NOT NULL,
    status          VARCHAR(32)  NOT NULL,
    params_json     TEXT,
    kpi_json        TEXT,
    entity_stats_json TEXT,
    results_hash    VARCHAR(64),
    error_message   VARCHAR(4096),
    created_at      TIMESTAMP    NOT NULL,
    started_at      TIMESTAMP,
    completed_at    TIMESTAMP,
    created_by      VARCHAR(128)
);

CREATE INDEX IF NOT EXISTS idx_sim_runs_experiment ON sim_runs (experiment_id);
CREATE INDEX IF NOT EXISTS idx_sim_runs_job ON sim_runs (job_id);
CREATE INDEX IF NOT EXISTS idx_sim_runs_model_path ON sim_runs (model_path);
